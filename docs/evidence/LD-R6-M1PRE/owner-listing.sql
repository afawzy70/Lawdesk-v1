BEGIN TRANSACTION READ ONLY;
\echo == schema and database owners
SELECT 'schema' AS kind, nspname AS name, pg_get_userbyid(nspowner) AS owner FROM pg_namespace WHERE nspname IN ('lawdesk', 'public')
UNION ALL SELECT 'database', datname, pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database() ORDER BY 1, 2;
\echo == object owners in lawdesk and public, by kind
SELECT n.nspname, o.kind, pg_get_userbyid(o.owner) AS owner, count(*) FROM (
  SELECT relnamespace AS ns, 'relation ' || relkind::text AS kind, relowner AS owner FROM pg_class
  UNION ALL SELECT pronamespace, 'function', proowner FROM pg_proc
  UNION ALL SELECT typnamespace, 'type ' || typtype::text, typowner FROM pg_type) o
  JOIN pg_namespace n ON n.oid = o.ns WHERE n.nspname IN ('lawdesk', 'public') GROUP BY 1, 2, 3 ORDER BY 1, 2, 3;
\echo == objects in lawdesk or public NOT owned by lawdesk_owner (names)
SELECT n.nspname, c.relname, c.relkind, pg_get_userbyid(c.relowner) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  WHERE n.nspname IN ('lawdesk', 'public') AND pg_get_userbyid(c.relowner) <> 'lawdesk_owner' ORDER BY 1, 2;
\echo == roles
SELECT rolname, rolcanlogin, rolsuper, rolcreaterole, rolcreatedb, rolreplication, rolbypassrls FROM pg_roles WHERE rolname NOT LIKE 'pg\_%' ORDER BY 1;
\echo == memberships
SELECT m.rolname AS member, g.rolname AS of FROM pg_auth_members a JOIN pg_roles m ON m.oid = a.member JOIN pg_roles g ON g.oid = a.roleid
  WHERE m.rolname LIKE 'lawdesk%' ORDER BY 1, 2;
\echo == stored role settings
SELECT r.rolname, d.datname, s.setconfig FROM pg_db_role_setting s LEFT JOIN pg_roles r ON r.oid = s.setrole LEFT JOIN pg_database d ON d.oid = s.setdatabase ORDER BY 1, 2;
\echo == default privileges
SELECT pg_get_userbyid(defaclrole) AS role, defaclnamespace::regnamespace::text AS schema, defaclobjtype, defaclacl FROM pg_default_acl ORDER BY 1, 2, 3;
\echo == case reference counter trigger
SELECT tgname, tgenabled FROM pg_trigger WHERE tgrelid = 'lawdesk.case_reference_counter'::regclass AND NOT tgisinternal;
\echo == lawdesk_app: tables where it holds TRUNCATE, TRIGGER or REFERENCES; and history writes
SELECT count(*) AS tables_with_truncate_trigger_references FROM pg_class c WHERE c.relnamespace = 'lawdesk'::regnamespace
  AND c.relkind IN ('r', 'p') AND has_table_privilege('lawdesk_app', c.oid, 'TRUNCATE, TRIGGER, REFERENCES');
SELECT has_table_privilege('lawdesk_app', 'lawdesk.flyway_schema_history', 'INSERT, UPDATE, DELETE') AS app_writes_history,
  has_any_column_privilege('lawdesk_app', 'lawdesk.flyway_schema_history', 'INSERT, UPDATE') AS app_writes_history_columns,
  has_schema_privilege('lawdesk_app', 'lawdesk', 'CREATE') AS app_creates_in_schema,
  has_database_privilege('lawdesk_app', current_database(), 'TEMPORARY') AS app_temporary;
ROLLBACK;
