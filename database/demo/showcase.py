"""Opt-in fictional data for the isolated CareLink MySQL training environments."""
import argparse
from datetime import datetime, timedelta, timezone
from getpass import getpass
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import NamedTemporaryFile

HERE = Path(__file__).resolve().parent
CLINICS = json.loads((HERE / "specialties.json").read_text(encoding="utf-8"))
BASE = dict(enumerate(("demo_admin", "demo_patient", "demo_doctor", "demo_surgeon",
                       "demo_exam", "demo_pharmacy", "demo_nurse"), 1001))


def roster():
    for clinic in CLINICS:
        dep = clinic["id"]
        for i, name in enumerate(clinic["staff"]):
            offset = (dep - 200) * 2 + i
            if i == 0 and dep in (201, 202):
                uid, doc, login = dep + 802, dep + 2800, BASE[dep + 802]
            elif i == 0 and dep in (207, 208, 209):
                uid, doc, login = dep + 804, dep + 2804, f"demo_triage_{dep-207}"
            else:
                uid, doc = 1200 + offset, 3300 + offset
                login = "demo_" + clinic["code"].lower() + ("_b" if i else "_a")
            yield clinic, i, uid, doc, login, name


def query(sql):
    p = subprocess.run(["docker", "exec", "-i", container, "sh", "-ec",
        'export MYSQL_PWD="$(cat /run/secrets/mysql_app)"; '
        'exec mysql --default-character-set=utf8mb4 -BN -ucarelink_app carelink_yu'],
        input=sql.encode(), capture_output=True)
    if p.returncode:
        # Never log SQL with password hashes.
        error = next((s for s in p.stderr.decode(errors="replace").splitlines()
                      if s.startswith("ERROR ")), "Database error")
        raise SystemExit(error.split(":")[0] + " (check seed IDs and schema)")
    return [line.split("\t") for line in p.stdout.decode().splitlines()]


def quoted(value):
    if any(ch in value for ch in "'\\\n\r\0"):
        raise ValueError("Unexpected character in fixture")
    return "'" + value + "'"


def tags(values):
    return "JSON_ARRAY(" + ",".join(map(quoted, values)) + ")"


def seed_users(sql, accounts, password):
    import bcrypt
    existing = {int(k): (v, h) for k, v, h in query(
        "SELECT id,username,password FROM sys_user WHERE id IN (" +
        ",".join(map(str, accounts)) + ") AND status='ENABLED' AND deleted=0")}
    if any(existing.get(k, (None,))[0] != v for k, v in BASE.items()):
        raise SystemExit("Expected the seven original demo accounts")
    if any(accounts[k] != login for k, (login, _) in existing.items()):
        raise SystemExit("Unexpected user in reserved ID range")
    names = {uid: name for _, _, uid, _, _, name in roster()}
    names.update({1005: "吴清扬", 1006: "罗星辰"})
    for uid, login in accounts.items():
        if uid in existing and bcrypt.checkpw(password, existing[uid][1].encode()):
            continue
        hashed = bcrypt.hashpw(password, bcrypt.gensalt(rounds=12, prefix=b"2a")).decode()
        if uid in existing:
            sql.append(f"UPDATE sys_user SET password='{hashed}' WHERE id={uid} AND username={quoted(login)};")
        else:
            sql.append(f"INSERT INTO sys_user(id,username,password,real_name) "
                       f"VALUES({uid},{quoted(login)},'{hashed}',{quoted(names[uid])});")
            role_id = uid + (110 if uid < 1200 else 100)
            sql.append(f"INSERT INTO sys_user_role(id,user_id,role_id) VALUES({role_id},{uid},103);")
    for uid, name in names.items():
        sql.append(f"UPDATE sys_user SET real_name={quoted(name)} WHERE id={uid} AND username={quoted(accounts[uid])};")


def room_id(dep):
    return dep + (200 if dep <= 203 else 204)


def seed_clinics(sql):
    departments = {int(k): (v, n) for k, v, n in query("SELECT id,department_code,department_name FROM department")}
    doctors = {int(k): int(v) for k, v in query("SELECT id,user_id FROM doctor")}
    rooms = {int(k): int(v) for k, v in query("SELECT id,department_id FROM clinic_room")}
    for index, c in enumerate(CLINICS):
        dep, name = c["id"], quoted(c["name"])
        code = ("" if dep <= 203 else "DEMO_") + c["code"]
        if dep in departments and departments[dep] != (code, c["name"]):
            raise SystemExit(f"Department conflict {dep}")
        if dep not in departments:
            sql.append(f"INSERT INTO department(id,department_code,department_name,sort_order) "
                       f"VALUES({dep},{quoted(code)},{name},{dep-130});")
        location = quoted(f"门诊楼{index//6+1}层 {index//6+1}0{index%6+1}室")
        scope = quoted("、".join(c["tags"]) + "等问题的门诊评估")
        sql.append(f"UPDATE department SET service_scope={scope},keywords={tags(c['tags'])},"
                   f"location={location} WHERE id={dep};")
        room = room_id(dep)
        if rooms.get(room, dep) != dep:
            raise SystemExit(f"Room conflict {room}")
        if room not in rooms:
            sql.append(f"INSERT INTO clinic_room(id,department_id,code,name) "
                       f"VALUES({room},{dep},'DEMO-R{room}',CONCAT({name},'诊室'));")
        sql.append(f"UPDATE clinic_room SET location={location} WHERE id={room};")
    for c, i, uid, doc, _, name in roster():
        dep = c["id"]
        if doctors.get(doc, uid) != uid:
            raise SystemExit(f"Doctor conflict {doc}")
        if doc not in doctors:
            sql.append(f"INSERT INTO doctor(id,user_id,employee_no,gender) VALUES({doc},{uid},'DEMO-D{doc}','UNKNOWN');")
            sql.append(f"INSERT INTO doctor_department(id,doctor_id,department_id,is_primary,outpatient_enabled) "
                       f"VALUES({doc+100},{doc},{dep},1,1);")
        focus = c["tags"][-2:] if i else c["tags"][:2]
        title = "主任医师" if i else "主治医师"
        description = quoted(f"{c['name']}{title}，关注{'、'.join(focus)}等问题。")
        sql.append(f"UPDATE doctor SET title='{title}',specialty={quoted('、'.join(focus))},"
                   f"specialty_tags={tags(focus)},introduction={description} WHERE id={doc};")


def seed_knowledge(sql):
    base = HERE / "demo-knowledge.sql"
    if not base.exists():
        base = HERE.parents[1] / "backend/carelink-yu/src/main/resources/demo-knowledge.sql"
    for start, path in [(8101, base), (8151, HERE / "extra-knowledge.sql")]:
        count, demo = query("SELECT COUNT(*),SUM(review_status='DEMO') FROM disease_knowledge "
                            f"WHERE id BETWEEN {start} AND {start+49}")[0]
        if count == "0":
            sql.append(path.read_text(encoding="utf-8"))
        elif (count, demo) != ("50", "50"):
            raise SystemExit("Unexpected knowledge records in fixture range")
    for c in CLINICS:
        dep = c["id"]
        reason = quoted(c["name"] + "门诊评估")
        for ref in c["links"]:
            sql.append(f"""INSERT INTO disease_department(id,disease_id,department_id,priority,recommendation_reason)
                SELECT {200000+dep*100+ref},{8100+ref},{dep},1,{reason} WHERE NOT EXISTS
                (SELECT 1 FROM disease_department WHERE disease_id={8100+ref} AND department_id={dep});""")


def seed_slots(sql, first, last):
    plans = {(int(dep), start): int(k) if state == "PUBLISHED" else None
             for k, dep, start, state in query("SELECT id,department_id,start_date,status FROM week_plan "
                                               f"WHERE end_date>='{first}' AND start_date<='{last}' ORDER BY revision")}
    busy = query(f"""SELECT work_date,doctor_id,room_id,shift_period_id,department_id,HOUR(start_time),
                      TIME_TO_SEC(TIME(end_time)) FROM schedule WHERE work_date BETWEEN '{first}' AND '{last}'""")
    shifts = {(day, int(dep), int(period)) for day, _, _, period, dep, _, _ in busy}
    assigned = {(day, int(dep), int(doc)) for day, doc, _, _, dep, _, _ in busy}
    occupied = [(day, int(doc), int(room), int(start), int(end)) for day, doc, room, _, _, start, end in busy]
    doctors = {(c["id"], i): doc for c, i, _, doc, _, _ in roster()}
    added = []
    for delta in range((last-first).days+1):
        day = first + timedelta(days=delta)
        monday = day - timedelta(days=day.weekday())
        year, week, _ = day.isocalendar()
        for clinic in CLINICS:
            dep = clinic["id"]
            room = room_id(dep)
            key = dep, str(monday)
            if key not in plans:
                plans[key] = 10_000_000_000 + monday.toordinal()*1000 + dep
                sql.append(f"""INSERT INTO week_plan(id,department_id,week_code,start_date,end_date,
                    source_type,status,published_at,published_by,created_by)
                    VALUES({plans[key]},{dep},'{year}-W{week:02}','{monday}','{monday+timedelta(days=6)}',
                    'MANUAL','PUBLISHED',UTC_TIMESTAMP(3),1001,1001);""")
            if plans[key] is None:
                continue
            # 08:00-12:00 and 14:00-17:00 Asia/Shanghai, stored as UTC.
            for shift, (start, end) in enumerate(((0, 4), (6, 9))):
                if (str(day), dep, 501+shift) in shifts:
                    continue
                i = (day.toordinal() + dep + shift) % 2
                if (str(day), dep, doctors[dep, i]) in assigned:
                    i = 1 - i
                doc = doctors[dep, i]
                if any(d == str(day) and (dr == doc or r == room) and a < end and b > start*3600
                       for d, dr, r, a, b in occupied):
                    continue
                level = 301 if not i else (303 if (day.toordinal()+dep)%5 == 0 else 302)
                sid = 20_000_000_000 + day.toordinal()*1000 + dep*2 + shift
                sql.append(f"""INSERT INTO schedule(id,week_plan_id,doctor_id,department_id,room_id,shift_period_id,
                    work_date,start_time,end_time,slot_duration_minutes,capacity_per_slot,registration_level_id,
                    registration_level_name,registration_fee,status,created_by,remark)
                    SELECT {sid},{plans[key]},{doc},{dep},{room},{501+shift},'{day}','{day} {start:02}:00:00',
                    '{day} {end:02}:00:00',15,1,id,registration_level_name,registration_fee,'PUBLISHED',1001,'DEMO_SHOWCASE'
                    FROM registration_level WHERE id={level} AND status='ENABLED' AND deleted=0;""")
                added.append(sid)
    if added:
        numbers = " UNION ALL ".join(f"SELECT {i} n" for i in range(16))
        sql.append(f"""INSERT INTO schedule_slot(id,schedule_id,start_time,end_time,capacity)
            SELECT s.id*100+n,s.id,TIMESTAMPADD(MINUTE,15*n,s.start_time),
            TIMESTAMPADD(MINUTE,15*(n+1),s.start_time),1 FROM schedule s CROSS JOIN ({numbers}) seq
            WHERE s.id IN ({','.join(map(str,added))}) AND s.remark='DEMO_SHOWCASE'
            AND TIMESTAMPADD(MINUTE,15*(n+1),s.start_time)<=s.end_time;""")
    return len(added)


def main():
    global container
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--yu-test", action="store_true")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--set-password", action="store_true", help="Install or update demo data and prompt for a shared password")
    mode.add_argument("--refresh-slots", action="store_true", help="Only add missing shifts for the next 14 days")
    args = parser.parse_args()
    if args.yu_test:
        container = "carelink-mysql-1"
        credentials = Path("/opt/carelink/secrets/demo_accounts.tsv")
        if not Path("/opt/carelink/apps/yu/current.env").exists():
            raise SystemExit("Expected the yu-test deployment")
    else:
        container = "carelink-yu-dev"
        credentials = Path.home()/".carelink/yu-dev/demo_accounts.tsv"
        label = subprocess.check_output(["docker","inspect","-f",'{{index .Config.Labels "carelink.dev"}}',container],text=True)
        if label.strip() != "yu-local":
            raise SystemExit("Expected the local carelink.dev=yu-local container")
    accounts = {**BASE, **{uid: login for _, _, uid, _, login, _ in roster()}}
    if not credentials.is_file() or credentials.is_symlink():
        raise SystemExit("Expected existing demo credential file")
    if query("SELECT COUNT(*) FROM registration_level WHERE id IN (301,302,303) AND status='ENABLED' AND deleted=0") != [["3"]]:
        raise SystemExit("Expected the three demo registration levels")
    sql = ["START TRANSACTION;"]
    temp = None
    if args.set_password:
        saved = {line.split("\t")[0] for line in credentials.read_text(encoding="utf-8").splitlines()}
        if not saved.issubset(set(accounts.values())):
            raise SystemExit("Unexpected credentials in demo file")
        password = getpass("Demo password: ") if sys.stdin.isatty() else sys.stdin.readline().rstrip("\r\n")
        if not password.isprintable() or not 4 <= len(password.encode()) <= 72 or not password.strip():
            raise SystemExit("Invalid demo password")
        seed_users(sql, accounts, password.encode())
        seed_clinics(sql)
        seed_knowledge(sql)
    else:
        installed = {tuple(row) for row in query("""SELECT d.id,u.id,u.username,dd.department_id FROM doctor d
            JOIN sys_user u ON u.id=d.user_id JOIN doctor_department dd ON dd.doctor_id=d.id
            WHERE dd.outpatient_enabled=1 AND dd.status='ENABLED' AND u.status='ENABLED' AND d.status='ACTIVE'""")}
        for c, _, uid, doc, login, _ in roster():
            if (str(doc), str(uid), login, str(c["id"])) not in installed:
                raise SystemExit("Install the complete demo roster first")
    first = datetime.now(timezone(timedelta(hours=8))).date() + timedelta(days=1)
    last = first + timedelta(days=13)
    count = seed_slots(sql, first, last)
    try:
        if args.set_password:
            with NamedTemporaryFile(mode="w", encoding="utf-8", dir=credentials.parent, delete=False) as f:
                temp = Path(f.name)
                for login in accounts.values():
                    f.write(f"{login}\t{password}\n")
        query("\n".join(sql + ["COMMIT;"]))
        if temp:
            os.replace(temp, credentials)
    finally:
        if temp and temp.exists():
            temp.unlink()
    print(f"{first} to {last}: {count} new shifts. Passwords synchronized: {args.set_password}")


if __name__ == "__main__":
    main()
