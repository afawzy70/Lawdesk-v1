S=/tmp/claude-1002/-home-aiagent-workspaces-lawdesk-claude-qa/62c6419c-d6c9-4ef9-911b-69693c6ba048/scratchpad
$S/pg/bin/pg_ctl -D $S/m1/data stop -m fast >/dev/null 2>&1
bash $S/m1/setup.sh && cd $S/m1 && $S/venv/bin/python legacy.py && $S/venv/bin/python transfer.py | tail -3
