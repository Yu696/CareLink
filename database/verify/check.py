"""Read-only check of the database contract. Run from the Docker host."""
from pathlib import Path
import os
import re
import subprocess

container = os.getenv("MYSQL_CONTAINER", "carelink-yu-dev")
cmd = ["docker", "exec", "-i", container, "sh", "-ec",
       'export MYSQL_PWD="$(cat /run/secrets/mysql_app)"; '
       'exec mysql --default-character-set=utf8mb4 -h127.0.0.1 -ucarelink_app --batch --skip-column-names carelink_yu']


def query(sql, error=None):
    p = subprocess.run(cmd, input=sql.encode(), capture_output=True, timeout=30)
    log = p.stderr.decode(errors="replace")
    if error is None:
        if p.returncode:
            raise RuntimeError(log)
    elif not p.returncode or f"ERROR {error} " not in log:
        raise RuntimeError(f"Expected MySQL error {error}, got {log or 'success'}")
    return p.stdout.decode().strip()


def check_schema():
    expected = {}
    indexes = set()
    migrations = Path(__file__).resolve().parents[1] / 'migration'
    for path in migrations.glob('V*__create_*.sql'):
        for line in path.read_text(encoding='utf-8').splitlines():
            if line.startswith("CREATE TABLE "):
                table = line.split('`')[1]
            if line.startswith("    `"):
                _, key, spec = line.split('`', 2)
                expected[table, key] = (spec.split()[0].lower(), "NO" if ' NOT NULL' in spec else 'YES')
            match = re.match(r'    (UNIQUE )?KEY (\w+) \((.*)\),?$', line)
            if match:
                cols = re.findall(r'`(\w+)`', match[3])
                indexes.add((table, match[2], "0" if match[1] else "1", ','.join(cols) or 'FUNCTION'))
    actual = {}
    for line in query("""SELECT table_name,column_name,column_type,is_nullable
        FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name <> 'flyway_schema_history'""").splitlines():
        table, key, typ, nullable = line.split('\t')
        actual[table, key] = (typ, nullable)
    if actual != expected or len(actual) != 459 or len({t for t,k in actual}) != 34:
        raise RuntimeError(f"Column mismatch: {set(actual.items()) ^ set(expected.items())}")
    actual_idx = {tuple(line.split('\t')) for line in query("""
        SELECT table_name,index_name,non_unique,
               GROUP_CONCAT(COALESCE(column_name,'FUNCTION') ORDER BY seq_in_index)
        FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name <> 'flyway_schema_history' AND index_name <> 'PRIMARY'
        GROUP BY table_name,index_name,non_unique""").splitlines()}
    if indexes != actual_idx or len(indexes) != 70:
        raise RuntimeError(f"Index mismatch: {indexes ^ actual_idx}")
    limits = query("""SELECT constraint_type, COUNT(*) FROM information_schema.table_constraints
        WHERE table_schema=DATABASE() AND table_name <> 'flyway_schema_history'
        GROUP BY constraint_type""")
    if dict(row.split('\t') for row in limits.splitlines()) != {
        "PRIMARY KEY": "34", "UNIQUE": "44", "CHECK": "90"
    }:
        raise RuntimeError(limits)
    if query("SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND type='SQL'") != '11':
        raise RuntimeError('Migration count')
    counts = query("""SELECT (SELECT COUNT(*) FROM sys_role),
         (SELECT COUNT(*) FROM department), (SELECT COUNT(*) FROM registration_level),
         (SELECT COUNT(*) FROM clinic_room), (SELECT COUNT(*) FROM shift_period)""")
    if counts != '11\t6\t3\t3\t2':
        raise RuntimeError('Unexpected baseline: ' + counts)
    print("V11 PASS: 34 tables, 459 columns, 34 PK, 44 unique, 26 regular, 90 CHECK")
    print("Baseline PASS: roles/departments/levels/rooms/shifts", counts)


def check_demo():
    result = query("""
    SELECT GROUP_CONCAT(CONCAT(d.id,':',dd.department_id) ORDER BY d.id)
    FROM doctor d JOIN sys_user u ON u.id=d.user_id
    JOIN sys_user_role ur ON ur.user_id=u.id JOIN sys_role r ON r.id=ur.role_id
    JOIN doctor_department dd ON dd.doctor_id=d.id JOIN department s ON s.id=dd.department_id
    WHERE u.username LIKE 'demo%' AND u.deleted=0 AND u.status='ENABLED'
      AND d.deleted=0 AND d.status='ACTIVE' AND r.role_code='DOCTOR' AND r.status='ENABLED'
      AND dd.status='ENABLED' AND dd.outpatient_enabled=1 AND s.status='ENABLED' AND s.deleted=0;
    SELECT COUNT(*) FROM schedule_slot ss JOIN schedule s ON ss.schedule_id=s.id
      JOIN week_plan w ON w.id=s.week_plan_id
      WHERE ss.id BETWEEN 5001 AND 5032 AND ss.start_time >= s.start_time AND ss.end_time <= s.end_time
        AND s.department_id=w.department_id AND s.work_date BETWEEN w.start_date AND w.end_date;
    SELECT COUNT(*) FROM sys_user WHERE id BETWEEN 1001 AND 1007 AND password LIKE '$2a$12$%';
    SELECT GROUP_CONCAT(patient_id) FROM user_patient_relation
        WHERE user_id=1002 AND status='ACTIVE' AND is_default=1;
    """)
    if result.splitlines() != ['3001:201,3002:202', '32', '7', '2001']:
        raise RuntimeError("Demo mismatch: " + result)
    print("Demo PASS: 2 eligible doctor/department pairs, 32 slots, 7 BCrypt credentials, 1 default patient")


if __name__ == '__main__':
    import sys
    check_schema()
    if '--demo' in sys.argv:
        check_demo()
