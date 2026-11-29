-- lawdesk-sql: verify-ownership
-- Read-only inspection of a deployed installation, run by the pipeline after every deployment (deploy/preflight/recovery.py) as a
-- superuser inside the lawdesk database. One line per check, "name|t" or "name|f". It cannot write: the transaction is READ ONLY
-- and is rolled back. Only an aggregate verdict is ever published; these lines stay on the host.
BEGIN TRANSACTION READ ONLY;
WITH
  runtime(r) AS (VALUES ('lawdesk_app'), ('lawdesk_dml'), ('lawdesk_legal'), ('lawdesk_operator')),
  lawdesk(r) AS (SELECT r FROM runtime UNION ALL VALUES ('lawdesk_owner')),
  tables AS (SELECT oid FROM pg_class WHERE relnamespace = to_regnamespace('lawdesk') AND relkind IN ('r', 'p', 'v', 'm', 'f'))
SELECT check_name, passed FROM (
  SELECT 1 AS n, 'the application schema belongs to the schema owner' AS check_name,
    coalesce((SELECT pg_get_userbyid(nspowner) = 'lawdesk_owner' FROM pg_namespace WHERE nspname = 'lawdesk'), false) AS passed
  UNION ALL SELECT 2, 'every object in the application schema belongs to the schema owner', NOT EXISTS (
    SELECT FROM pg_class WHERE relnamespace = to_regnamespace('lawdesk') AND pg_get_userbyid(relowner) <> 'lawdesk_owner'
    UNION ALL SELECT FROM pg_proc WHERE pronamespace = to_regnamespace('lawdesk') AND pg_get_userbyid(proowner) <> 'lawdesk_owner'
    UNION ALL SELECT FROM pg_type WHERE typnamespace = to_regnamespace('lawdesk') AND pg_get_userbyid(typowner) <> 'lawdesk_owner')
  UNION ALL SELECT 3, 'no runtime role owns an object, a schema or the database', NOT EXISTS (
    SELECT FROM pg_shdepend d JOIN pg_roles o ON o.oid = d.refobjid WHERE d.deptype = 'o' AND o.rolname IN (SELECT r FROM runtime))
  UNION ALL SELECT 4, 'the five roles exist', (SELECT count(*) = 5 FROM pg_roles WHERE rolname IN (SELECT r FROM lawdesk))
  UNION ALL SELECT 5, 'no application role has a power attribute', NOT EXISTS (
    SELECT FROM pg_roles p WHERE (p.rolname IN (SELECT r FROM lawdesk) OR EXISTS (
        SELECT FROM pg_auth_members a JOIN pg_roles g ON g.oid = a.roleid WHERE a.member = p.oid AND g.rolname = 'lawdesk_operator'
          AND p.rolname ~ '^op_'))
      AND (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls))
  UNION ALL SELECT 6, 'only the owner and the application can log in', NOT EXISTS (
    SELECT FROM pg_roles WHERE rolname IN ('lawdesk_dml', 'lawdesk_legal', 'lawdesk_operator') AND rolcanlogin)
  UNION ALL SELECT 7, 'memberships are only the designed ones', NOT EXISTS (
    SELECT FROM pg_auth_members a JOIN pg_roles m ON m.oid = a.member JOIN pg_roles g ON g.oid = a.roleid
    WHERE (m.rolname IN (SELECT r FROM lawdesk) AND NOT (m.rolname IN ('lawdesk_app', 'lawdesk_legal') AND g.rolname = 'lawdesk_dml'))
       -- a person's operator login (operator-login.sql) is designed: op_<name> in lawdesk_operator, and nothing else there
       OR (g.rolname = 'lawdesk_owner' AND NOT m.rolsuper)
       OR (g.rolname = 'lawdesk_operator' AND NOT m.rolsuper AND m.rolname !~ '^op_[a-z][a-z0-9_]{1,30}$'))
  UNION ALL SELECT 8, 'no stored role setting beyond the search path', NOT EXISTS (
    SELECT FROM pg_db_role_setting s LEFT JOIN pg_roles o ON o.oid = s.setrole LEFT JOIN pg_database d ON d.oid = s.setdatabase
      CROSS JOIN LATERAL unnest(s.setconfig) AS c(setting)
    WHERE (o.rolname IN (SELECT r FROM lawdesk) AND NOT (c.setting = 'search_path=lawdesk' AND s.setdatabase = 0))
       OR d.datname = current_database())
  UNION ALL SELECT 9, 'no runtime role has default privileges of its own', NOT EXISTS (
    SELECT FROM pg_default_acl WHERE pg_get_userbyid(defaclrole) IN (SELECT r FROM runtime))
  UNION ALL SELECT 10, 'the application holds row access only on every table', NOT EXISTS (
    SELECT FROM tables t CROSS JOIN runtime x WHERE EXISTS (SELECT FROM pg_roles WHERE rolname = x.r)
      AND has_table_privilege(x.r, t.oid, 'TRUNCATE, REFERENCES, TRIGGER, MAINTAIN'))
  UNION ALL SELECT 11, 'the application cannot write the migration history', coalesce((
    SELECT NOT has_table_privilege('lawdesk_app', h, 'INSERT, UPDATE, DELETE') AND NOT has_any_column_privilege('lawdesk_app', h, 'INSERT, UPDATE')
    FROM to_regclass('lawdesk.flyway_schema_history') AS h), false)
  UNION ALL SELECT 12, 'the application cannot create schemas, objects or temporary tables', NOT (
    has_schema_privilege('lawdesk_app', 'lawdesk', 'CREATE') OR has_schema_privilege('lawdesk_app', 'public', 'CREATE')
    OR has_database_privilege('lawdesk_app', current_database(), 'CREATE')
    OR has_database_privilege('lawdesk_app', current_database(), 'TEMPORARY'))
  UNION ALL SELECT 13, 'the application cannot switch triggers off', NOT has_parameter_privilege('lawdesk_app', 'session_replication_role', 'SET')
  UNION ALL SELECT 14, 'no function runs with its owner rights for the application', NOT EXISTS (
    SELECT FROM pg_proc WHERE pronamespace = to_regnamespace('lawdesk') AND prosecdef AND has_function_privilege('lawdesk_app', oid, 'EXECUTE'))
  UNION ALL SELECT 15, 'the case reference counter guard is enabled', coalesce((
    SELECT bool_and(tgenabled = 'O') FROM pg_trigger WHERE tgrelid = to_regclass('lawdesk.case_reference_counter') AND NOT tgisinternal), false)
) checks ORDER BY n;
ROLLBACK;
