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
    # V12 uses portable inline constraints so H2 and MySQL run the same script.
    for line in (migrations/'V12__triage_knowledge.sql').read_text(encoding='utf-8').splitlines():
        if line.startswith("CREATE TABLE "):
            table = line.split()[2]
        column = re.match(r'    (\w+) (BIGINT|INT|VARCHAR\(\d+\))\s*', line)
        if column:
            expected[table, column[1]] = (column[2].lower(), "NO" if "NOT NULL" in line or "PRIMARY KEY" in line else "YES")
    expected['triage_result', 'direction_snapshot'] = ('text', 'YES')
    expected['triage_risk_record', 'risk_details'] = ('text', 'YES')
    indexes.update({('disease_knowledge','disease_name','0','disease_name'),
                    ('disease_department','disease_id','0','disease_id,department_id'),
                    ('disease_department','department_id','1','department_id')})
    actual = {}
    for line in query("""SELECT table_name,column_name,column_type,is_nullable
        FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name <> 'flyway_schema_history'""").splitlines():
        table, key, typ, nullable = line.split('\t')
        actual[table, key] = (typ, nullable)
    if actual != expected or len(actual) != 477 or len({t for t,k in actual}) != 36:
        raise RuntimeError(f"Column mismatch: {set(actual.items()) ^ set(expected.items())}")
    actual_idx = {tuple(line.split('\t')) for line in query("""
        SELECT table_name,index_name,non_unique,
               GROUP_CONCAT(COALESCE(column_name,'FUNCTION') ORDER BY seq_in_index)
        FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name <> 'flyway_schema_history' AND index_name <> 'PRIMARY'
        GROUP BY table_name,index_name,non_unique""").splitlines()}
    if indexes != actual_idx or len(indexes) != 73:
        raise RuntimeError(f"Index mismatch: {indexes ^ actual_idx}")
    limits = query("""SELECT constraint_type, COUNT(*) FROM information_schema.table_constraints
        WHERE table_schema=DATABASE() AND table_name <> 'flyway_schema_history'
        GROUP BY constraint_type""")
    if dict(row.split('\t') for row in limits.splitlines()) != {
        "PRIMARY KEY": "36", "UNIQUE": "46", "CHECK": "93", "FOREIGN KEY": "2"
    }:
        raise RuntimeError(limits)
    if query("SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND type='SQL'") != '13':
        raise RuntimeError('Migration count')
    counts = query("""SELECT (SELECT COUNT(*) FROM sys_role),
         (SELECT COUNT(*) FROM department), (SELECT COUNT(*) FROM registration_level),
         (SELECT COUNT(*) FROM clinic_room), (SELECT COUNT(*) FROM shift_period)""")
    baselines = {0: '11\t6\t3\t3\t2', 50: '11\t9\t3\t6\t2', 100: '11\t20\t3\t17\t2'}
    if counts != baselines.get(demo_knowledge_count()):
        raise RuntimeError('Unexpected baseline: ' + counts)
    print("V13 PASS: 36 tables, 477 columns, 36 PK, 46 unique, 27 regular, 93 CHECK, 2 FK")
    print("Baseline PASS: roles/departments/levels/rooms/shifts", counts)


def demo_knowledge_count():
    return int(query("SELECT COUNT(*) FROM disease_knowledge WHERE review_status='DEMO'"))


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
    pairs = '3001:201,3002:202'
    count = demo_knowledge_count()
    if count in (50, 100):
        pairs += ',3011:207,3012:208,3013:209'
    if count == 50:
        if query("SELECT COUNT(*) FROM schedule_slot WHERE schedule_id IN (4111,4112,4113)") != '36':
            raise RuntimeError("Triage demo slots missing")
    if count == 100:
        for dep in [201, 202, 203, *range(207, 221)]:
            for i in range(2):
                if i or dep not in (201, 202, 207, 208, 209):
                    pairs += f',{3300+(dep-200)*2+i}:{dep}'
        coverage = query("""
            SELECT COUNT(DISTINCT k.id), COUNT(DISTINCT dd.department_id)
            FROM disease_knowledge k JOIN disease_department dd ON dd.disease_id=k.id
            WHERE k.review_status='DEMO' AND k.status='ENABLED' AND k.source LIKE 'https://%';
            SELECT COUNT(DISTINCT u.real_name) FROM doctor d JOIN sys_user u ON u.id=d.user_id
            JOIN doctor_department dd ON dd.doctor_id=d.id WHERE dd.outpatient_enabled=1 AND u.username LIKE 'demo%';
            SELECT COUNT(*) FROM schedule s LEFT JOIN schedule_slot ss ON ss.schedule_id=s.id
            WHERE s.remark='DEMO_SHOWCASE' AND (ss.id IS NULL OR ss.start_time<s.start_time OR ss.end_time>s.end_time);
        """)
        if coverage.splitlines() != ['100\t17', '34', '0']:
            raise RuntimeError('Showcase data mismatch: ' + coverage)
    if result.splitlines() != [pairs, '32', '7', '2001']:
        raise RuntimeError("Demo mismatch: " + result)
    print("Demo PASS: eligible doctor/department pairs", pairs)


if __name__ == '__main__':
    import sys
    check_schema()
    if '--demo' in sys.argv:
        check_demo()
