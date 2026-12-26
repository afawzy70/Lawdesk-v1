# Personal data in the audit log: what is kept and for how long

Status: proposed retention, to be confirmed against the data-protection regulation before real data is entered.

## What a refused sign-in keeps (LD-082)

| Field | Content | Who sees it |
|---|---|---|
| `attempted_login` | the user name as typed, cut at 128 characters; also when no such account exists | holders of `AUDIT_VIEW` |
| `client_address` | the address of the caller, as the reverse proxy forwards it | holders of `AUDIT_VIEW` |

A password is never stored, in any field, by any path. Both fields are empty for every other kind of event and for events stored before LD-082.

## Retention

- **180 days** for `attempted_login` and `client_address`.
- The event itself (who, what, when, outcome, reason) is **not** deleted: the audit log stays append-only.
- After 180 days only the two fields above are emptied, by a maintenance procedure that must exist before real data is entered. It empties those two columns on events older than the period and nothing else, never deletes a row, and writes its own audit event (what, how many, when, by whom). The database refuses every other update of an audit event.
- The period is provisional and is reviewed with the data-protection regulation.

## Open

The procedure is not built yet (tracked for the step before real data).
