set -e
S=/tmp/claude-1002/-home-aiagent-workspaces-lawdesk-claude-qa/62c6419c-d6c9-4ef9-911b-69693c6ba048/scratchpad
rm -rf $S/m1/data; $S/pg/bin/initdb -D $S/m1/data -U postgres --auth=trust >/dev/null
$S/pg/bin/pg_ctl -D $S/m1/data -o "-p 55481 -h 127.0.0.1 -k /tmp" -l $S/m1/pg.log -w start >/dev/null
echo started
