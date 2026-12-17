package jp.example.attendance.demo;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Compare two disposable schemas without comparing random IDs, wall-clock times or Flyway
 * internals.
 */
record DemoSchemaSnapshot(
    List<String> definitions, Map<String, Long> rows, Map<String, List<String>> organization) {
  static DemoSchemaSnapshot read(JdbcTemplate jdbc, String schema) {
    if (!schema.matches("(demo|reference)_[0-9a-f]{32}")) throw new IllegalArgumentException();
    var definitions =
        jdbc.queryForList(
            """
            WITH scope AS (SELECT ?::name AS s)
            SELECT replace(definition, s || '.', '') AS canonical
            FROM scope, LATERAL (
              SELECT concat_ws('|', 'column', table_name, ordinal_position, column_name, data_type,
                               is_nullable, is_identity, character_maximum_length, column_default) AS definition
              FROM information_schema.columns WHERE table_schema=s AND table_name <> 'flyway_schema_history'
              UNION ALL
              SELECT concat_ws('|', 'constraint', conrelid::regclass, conname, pg_get_constraintdef(oid))
              FROM pg_catalog.pg_constraint WHERE connamespace=s::regnamespace
              UNION ALL
              SELECT 'index|' || indexdef FROM pg_catalog.pg_indexes WHERE schemaname=s
              UNION ALL
              SELECT 'function|' || pg_get_functiondef(oid)
              FROM pg_catalog.pg_proc WHERE pronamespace=s::regnamespace
            ) objects
            ORDER BY canonical
            """,
            String.class,
            schema);
    var counts = new TreeMap<String, Long>();
    for (String table :
        jdbc.queryForList(
            "SELECT tablename FROM pg_tables WHERE schemaname=? AND tablename <> 'flyway_schema_history'",
            String.class,
            schema)) {
      if (!table.matches("[a-z_]+")) throw new IllegalArgumentException();
      counts.put(
          table, jdbc.queryForObject("SELECT count(*) FROM " + schema + "." + table, Long.class));
    }
    var organization = new TreeMap<String, List<String>>();
    for (String table :
        List.of(
            "employees",
            "departments",
            "employee_department_memberships",
            "department_view_grants",
            "department_sync_view_grants",
            "employee_administrators",
            "event_organizers")) {
      organization.put(
          table,
          jdbc.queryForList(
              "SELECT (to_jsonb(t) - 'updated_at')::text AS data FROM "
                  + schema
                  + "."
                  + table
                  + " t ORDER BY data",
              String.class));
    }
    return new DemoSchemaSnapshot(definitions, counts, organization);
  }
}
