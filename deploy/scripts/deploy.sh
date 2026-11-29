#!/usr/bin/env bash
# Deploys one LawDesk release to the staging stack and rolls back automatically if it does not become healthy.
#
#   deploy.sh <40-character commit sha>
#
# Environment:
#   LAWDESK_REGISTRY      required; images are <registry>/backend:<sha> and <registry>/web:<sha>
#   LAWDESK_IMAGE_SOURCE  "registry" (default: pull the images) or "local" (images were built on this host)
#   LAWDESK_STATE_DIR     release state and history (default /srv/deployments/lawdesk/state)
#   LAWDESK_RELEASES_DIR  optional; <dir>/<sha>/deploy/compose.yaml is used for that release, so a rollback runs the
#                         previous release with its own compose file
#   LAWDESK_ENV_FILE      optional compose --env-file (default deploy/staging.env when present)
#   LAWDESK_BACKUP_DIR    optional; the database is dumped there before a new release starts (newest 10 kept; protected/
#                         inside it is never rotated, see deploy/preflight/recovery.py)
#   LAWDESK_ROLLBACK      set by rollback.sh: privilege audit findings are logged, not fatal and nothing is rehearsed
#   LAWDESK_PREFLIGHT     "off" skips the rehearsal and the recovery checks (rollback-drill.sh only; the gate never sets it)
# Exit codes: 0 deployed, 1 failed (rolled back when possible), 2 usage, 3 another deployment running,
# 4 failed and the rollback failed too. Every docker call is scoped to the lawdesk-staging project.
set -euo pipefail

if [[ $# -ne 1 || ! $1 =~ ^[0-9a-f]{40}$ ]]; then
    echo "usage: deploy.sh <40-character lowercase commit sha>" >&2
    exit 2
fi
if [[ -z ${LAWDESK_REGISTRY:-} ]]; then
    echo "deploy: LAWDESK_REGISTRY is not set (see deploy/staging.env.example)" >&2
    exit 2
fi
image_source=${LAWDESK_IMAGE_SOURCE:-registry}
if [[ $image_source != registry && $image_source != local ]]; then
    echo "deploy: LAWDESK_IMAGE_SOURCE must be 'registry' or 'local'" >&2
    exit 2
fi

release=$1
script_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
deploy_dir=$(dirname "$script_dir")
state_dir=${LAWDESK_STATE_DIR:-/srv/deployments/lawdesk/state}
backup_dir=${LAWDESK_BACKUP_DIR:-}
mkdir -p "$state_dir"

exec 9>"$state_dir/deploy.lock"
if ! flock -n 9; then
    echo "deploy: another deployment is in progress" >&2
    exit 3
fi

env_file=${LAWDESK_ENV_FILE:-}
if [[ -z $env_file && -f $deploy_dir/staging.env ]]; then
    env_file=$deploy_dir/staging.env
fi

# The compose command for one release: its own compose file when the host keeps one directory per release.
compose_for() {
    local file=$deploy_dir/compose.yaml
    if [[ -n ${LAWDESK_RELEASES_DIR:-} && -f $LAWDESK_RELEASES_DIR/$1/deploy/compose.yaml ]]; then
        file=$LAWDESK_RELEASES_DIR/$1/deploy/compose.yaml
    fi
    compose_dir=$(dirname "$file")
    compose=(docker compose -p lawdesk-staging -f "$file")
    if [[ -n $env_file ]]; then
        compose+=(--env-file "$env_file")
    fi
}

log() {
    echo "$(date -u +%FT%TZ) $*" | tee -a "$state_dir/history.log" >&2
}

read_state() {
    [[ -f $state_dir/$1 ]] && cat "$state_dir/$1" || true
}

# Locally built images are accepted only when their revision label names the release they are tagged for (QAD-017).
local_images_match() {
    local name revision
    for name in backend web; do
        revision=$(docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' \
            "$LAWDESK_REGISTRY/$name:$1" 2> /dev/null) || { echo "deploy: image $name:$1 is not built" >&2; return 1; }
        if [[ $revision != "$1" ]]; then
            echo "deploy: image $name:$1 carries revision '$revision', not $1" >&2
            return 1
        fi
    done
}

# Runs the given SQL files (in order, one psql session) as the database superuser inside the db container.
run_sql() {
    local tag=$1 database=$2
    shift 2
    cat "$@" | LAWDESK_TAG=$tag "${compose[@]}" exec -T db psql -v ON_ERROR_STOP=1 -U postgres -d "$database" -q
}

# The migration job. Its output stays on the host: this script's output is published by CI, and a failed migration can
# quote row values. Only Flyway's progress lines are repeated.
migrate() {
    local tag=$1 output=$state_dir/migrate-$1.log status=0
    (umask 077 && LAWDESK_TAG=$tag timeout --foreground 600 "${compose[@]}" run --rm -T migrate > "$output" 2>&1) || status=$?
    grep -oE '(Successfully (validated|applied)[^"]*|Migrating schema[^"]*|Schema [^"]* is up to date[^"]*)' "$output" || true
    if [[ $status != 0 ]]; then
        echo "deploy: the migration job failed (exit $status); details on the host in state/${output##*/}" >&2
    fi
    return "$status"
}

# The backend that is now running must be the image built from the released commit, whatever its tag says.
verify_running() {
    local image revision
    [[ $image_source == local ]] || return 0
    image=$(LAWDESK_TAG=$1 "${compose[@]}" images -q backend) || return 1
    revision=$(docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$image") || return 1
    if [[ $revision != "$1" ]]; then
        echo "deploy: the running backend runs revision '$revision', not $1" >&2
        return 1
    fi
    log "verified the running backend: revision $1"
    image=$(LAWDESK_TAG=$1 "${compose[@]}" images -q web) || return 1
    revision=$(docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$image") || return 1
    if [[ $revision != "$1" ]]; then
        echo "deploy: the running web server runs revision '$revision', not $1" >&2
        return 1
    fi
    log "verified the running web server: revision $1"
}

# M1-pre: before anything touches a running installation, the release is rehearsed on a fresh backup of its database
# (deploy/preflight). A failure refuses the deployment with nothing changed. Never during a rollback.
preflight() {
    if [[ -z $backup_dir || -z $current || $release == "$current" || -n ${LAWDESK_ROLLBACK:-} ]]; then
        return 0
    fi
    if [[ ${LAWDESK_PREFLIGHT:-on} == off ]]; then
        log "preflight skipped for $release: LAWDESK_PREFLIGHT=off"
        return 0
    fi
    compose_for "$release"
    # About twice the slowest rehearsal measured on staging (906 s on 2026-11-29; 649 s the day before). SIGTERM at the limit lets
    # the rehearsal remove its containers; SIGKILL only if it then hangs.
    local preflight_limit=1800 started=$SECONDS status=0 took
    timeout --foreground --kill-after=120 "$preflight_limit" python3 -I "$deploy_dir/preflight/preflight.py" --release "$release" \
        --current "$current" --project lawdesk-staging --registry "$LAWDESK_REGISTRY" --sql-dir "$compose_dir/postgres" \
        --backup-dir "$backup_dir" --report-dir "$state_dir/preflight" || status=$?
    took=$((SECONDS - started))
    log "preflight took $took s of the $preflight_limit s limit (exit $status)"
    if [[ $status == 124 || $status == 137 ]]; then
        log "preflight exceeded its $preflight_limit s limit and was stopped"
    elif ((took > preflight_limit * 3 / 4)); then
        log "warning: preflight used more than three quarters of its limit"
    fi
    return "$status"
}

# The recovery point of this deployment (deploy/preflight/recovery.py): "protect" before anything changes, "verify" once the
# release is serving. Not during a rollback, and not for a release that predates the verification SQL.
recovery() {
    local phase=$1
    shift
    if [[ -z $recovery_point || -n ${LAWDESK_ROLLBACK:-} || ${LAWDESK_PREFLIGHT:-on} == off ]]; then
        return 0
    fi
    compose_for "$release"
    [[ -f $compose_dir/postgres/verify-ownership.sql ]] || return 0
    local started=$SECONDS status=0
    timeout --foreground --kill-after=60 900 python3 -I "$deploy_dir/preflight/recovery.py" "$phase" --release "$release" \
        --project lawdesk-staging --sql-dir "$compose_dir/postgres" --backup-dir "$backup_dir" --report-dir "$state_dir/recovery" "$@" ||
        status=$?
    log "recovery $phase took $((SECONDS - started)) s of the 900 s limit (exit $status)"
    return "$status"
}

# Separated ownership (M1-pre): roles and ownership, migrations as the owner, then the privilege audit; only then may the
# backend start. The running backend is untouched until the final `up`, so a failure here leaves it serving.
# During a rollback an audit finding is reported but does not keep staging down.
prepare_split_database() {
    local tag=$1 mode=$2 sql=$compose_dir/postgres
    run_sql "$tag" postgres "$sql/database.sql" "$sql/roles.sql" "$sql/ownership.sql" "$sql/passwords.sql" &&
        migrate "$tag" &&
        run_sql "$tag" lawdesk "$sql/ownership.sql" || return 1
    if ! run_sql "$tag" lawdesk "$sql/audit.sql"; then
        if [[ $mode != rollback ]]; then
            return 1
        fi
        log "privilege audit reported findings for $tag during a rollback; recovery continues, investigate"
    fi
}

# Starts a release with its own compose file and verifies it with its own smoke test, so a rollback target is checked
# against its own contract and not the failed release's (QAD-021).
start_release() {
    local smoke=$script_dir/smoke.sh
    if [[ -n ${LAWDESK_RELEASES_DIR:-} && -x $LAWDESK_RELEASES_DIR/$1/deploy/scripts/smoke.sh ]]; then
        smoke=$LAWDESK_RELEASES_DIR/$1/deploy/scripts/smoke.sh
    fi
    compose_for "$1"
    if [[ $image_source == registry ]]; then
        LAWDESK_TAG=$1 "${compose[@]}" pull backend web || return 1
    else
        local_images_match "$1" || return 1
    fi
    # Database first, then its roles (idempotent; repairs a volume whose roles are missing), then the rest.
    LAWDESK_TAG=$1 "${compose[@]}" up -d --wait --wait-timeout 240 db || return 1
    if [[ -f $compose_dir/postgres/ownership.sql ]]; then
        prepare_split_database "$1" "${2:-deploy}" || return 1
    else
        # A release from before the separated ownership: its own role script and its own migrations at start-up. It works on a
        # split database as long as it needs no migration of its own. One older still has no script: the running copy is used.
        local role_sql=$compose_dir/postgres/app-role.sql
        [[ -f $role_sql ]] || role_sql=$deploy_dir/postgres/app-role.sql
        run_sql "$1" postgres "$role_sql" || return 1
    fi
    LAWDESK_TAG=$1 "${compose[@]}" up -d --wait --wait-timeout 240 &&
        verify_running "$1" &&
        LAWDESK_TAG=$1 LAWDESK_ENV_FILE=$env_file "$smoke"
}

# A password file generated once in the secrets directory (0700) and never printed. The first administrator's (LD-008.4:
# the operator reads it once; it must be changed at first sign-in) and the schema owner's, so that an existing host needs
# no manual step for the separated ownership.
ensure_secret() {
    local name=$1 bytes=$2 dir=${LAWDESK_SECRETS_DIR:-$deploy_dir/secrets} file
    file=$dir/$name.txt
    if [[ -f $file || ! -d $dir ]]; then
        return 0
    fi
    (umask 022 && openssl rand -hex "$bytes" > "$file.partial" && mv -- "$file.partial" "$file")
    log "generated the password file $name.txt"
}

# Dumps the running database before a new release can migrate it. Migrations are forward-only, so this dump is the
# way back from a bad schema change; it is restored by an operator, never automatically.
backup_database() {
    local name partial
    name=$backup_dir/$(date -u +%Y%m%dT%H%M%SZ)-$1.dump
    partial=$name.partial
    mkdir -p "$backup_dir"
    compose_for "$1"
    if ! (umask 077 && LAWDESK_TAG=$1 "${compose[@]}" exec -T db pg_dump -U postgres -d lawdesk -Fc > "$partial"); then
        rm -f -- "$partial"
        return 1
    fi
    mv -- "$partial" "$name"
    recovery_point=$name
    find "$backup_dir" -maxdepth 1 -name '*.dump' -printf '%T@ %p\n' | sort -rn | tail -n +11 | cut -d ' ' -f 2- |
        while read -r old; do rm -f -- "$old"; done
    log "backed up database to ${name##*/}"
}

current=$(read_state current-release)
recovery_point=""
log "deploying $release (current: ${current:-none})"
ensure_secret admin_bootstrap_password 16
ensure_secret db_owner_password 32

if [[ $image_source == local ]] && ! local_images_match "$release"; then
    log "refused $release: its images are not built on this host with revision $release"
    exit 1
fi
if [[ $image_source == registry && -n $current && $release != "$current" && -z ${LAWDESK_ROLLBACK:-} && -n $backup_dir ]]; then
    compose_for "$release"
    LAWDESK_TAG=$release "${compose[@]}" pull backend || { log "refused $release: its backend image cannot be pulled"; exit 1; }
fi
if ! preflight; then
    log "refused $release: preflight failed; $current keeps running"
    exit 1
fi
# The recovery point: taken after the rehearsal, immediately before anything changes.
if [[ -n $backup_dir && -n $current ]] && ! backup_database "$current"; then
    log "refused $release: database backup failed; $current keeps running"
    exit 1
fi

if ! recovery protect --dump "$recovery_point"; then
    log "refused $release: recovery point not verified; $current keeps running"
    exit 1
fi

if start_release "$release" "${LAWDESK_ROLLBACK:+rollback}"; then
    if [[ $release != "$current" ]]; then
        [[ -n $current ]] && echo "$current" > "$state_dir/previous-release"
        echo "$release" > "$state_dir/current-release"
    fi
    log "deployed $release"
    # A finding fails the pipeline but never rolls back on its own: users may already have written to the new release.
    if ! recovery verify; then
        log "post-deployment verification FAILED for $release; the release keeps running, investigate"
    fi
    exit 0
fi

log "failed $release"
# Fall back to the running release; if that is the one that just failed, to the one before it (QAD-013).
target=$current
if [[ $target == "$release" ]]; then
    target=$(read_state previous-release)
fi
if [[ -z $target || $target == "$release" ]]; then
    echo "deploy: no previous release to roll back to; staging needs attention" >&2
    exit 1
fi
if start_release "$target" rollback; then
    if [[ $target != "$current" ]]; then
        echo "$target" > "$state_dir/current-release"
        rm -f "$state_dir/previous-release"
    fi
    log "rolled back to $target"
    exit 1
fi
log "rollback to $target failed"
exit 4
