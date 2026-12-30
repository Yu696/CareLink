"""Install the opt-in fictional triage catalogue only in the local training container."""
from datetime import datetime, timedelta, timezone
from pathlib import Path
import secrets
import subprocess
import bcrypt

ROOT = Path(__file__).resolve().parents[2]
container = "carelink-yu-dev"
label = subprocess.check_output(["docker","inspect","-f",'{{index .Config.Labels "carelink.dev"}}',container],text=True)
if label.strip() != "yu-local":
    raise SystemExit("Expected the local carelink.dev=yu-local container")

def query(sql):
    return subprocess.run(["docker","exec","-i",container,"sh","-ec",
        'export MYSQL_PWD="$(cat /run/secrets/mysql_app)"; exec mysql --default-character-set=utf8mb4 -BN -ucarelink_app carelink_yu'],
        input=sql.encode(),stdout=subprocess.PIPE,check=True).stdout.decode().strip()

if query("SELECT COUNT(*) FROM sys_user WHERE (id=1001 AND username='demo_admin') OR (id=1002 AND username='demo_patient')") != "2":
    raise SystemExit("Run database/dev.py --demo first")
if query("SELECT COUNT(*) FROM disease_knowledge") != "0":
    raise SystemExit("Knowledge already exists. No changes made.")
sql = ["START TRANSACTION;", (ROOT/"backend/carelink-yu/src/main/resources/demo-knowledge.sql").read_text(encoding="utf-8")]
day = datetime.now(timezone(timedelta(hours=8))).date()+timedelta(days=1)
monday = day-timedelta(days=day.weekday())
week = day.strftime("%G-W%V")
for i,(code,name,scope,tags,lo,hi) in enumerate([
    ("RESP","呼吸内科","呼吸系统常见不适的门诊评估","咳嗽,咳痰,喘鸣",8101,8110),
    ("GI","消化内科","消化系统常见不适的门诊评估","反酸,烧心,腹胀,腹痛",8111,8120),
    ("ORTHO","骨科","骨关节与肌腱不适的门诊评估","关节痛,活动受限,肩痛",8142,8150)
]):
    # These roster-only identities have no shared or recoverable login password.
    password = bcrypt.hashpw(secrets.token_bytes(32),bcrypt.gensalt(prefix=b'2a')).decode()
    labels = "JSON_ARRAY(" + ",".join("'" + t + "'" for t in tags.split(",")) + ")"
    sql.append(f"""
    INSERT INTO department(id,department_code,department_name,service_scope,keywords,sort_order)
      VALUES({207+i},'DEMO_{code}','{name}','{scope}',{labels},{70+i});
    INSERT INTO sys_user(id,username,password,real_name) VALUES({1011+i},'demo_triage_{i}','{password}','演示{name}医生');
    INSERT INTO sys_user_role(id,user_id,role_id) VALUES({1121+i},{1011+i},103);
    INSERT INTO doctor(id,user_id,employee_no,gender,title,specialty,specialty_tags)
      VALUES({3011+i},{1011+i},'DEMO-T{i}','UNKNOWN','主治医师','{scope}',{labels});
    INSERT INTO doctor_department(id,doctor_id,department_id,is_primary,outpatient_enabled)
      VALUES({3111+i},{3011+i},{207+i},1,1);
    INSERT INTO clinic_room(id,department_id,code,name) VALUES({411+i},{207+i},'DEMO-T{i}','{name}演示诊室');
    INSERT INTO disease_department(id,disease_id,department_id,priority,recommendation_reason)
      SELECT id+2000,id,{207+i},1,'{scope}' FROM disease_knowledge WHERE id BETWEEN {lo} AND {hi};
    INSERT INTO week_plan(id,department_id,week_code,start_date,end_date,source_type,status,published_at,published_by,created_by)
      VALUES({4011+i},{207+i},'{week}','{monday}','{monday+timedelta(days=6)}','MANUAL','PUBLISHED',UTC_TIMESTAMP(3),1001,1001);
    INSERT INTO schedule(id,week_plan_id,doctor_id,department_id,room_id,shift_period_id,work_date,
      start_time,end_time,slot_duration_minutes,capacity_per_slot,registration_level_id,registration_level_name,registration_fee,status,created_by)
      SELECT {4111+i},{4011+i},{3011+i},{207+i},{411+i},502,'{day}','{day} 06:00:00','{day} 09:00:00',
        15,1,id,registration_level_name,registration_fee,'PUBLISHED',1001 FROM registration_level WHERE id=301;
    INSERT INTO schedule_slot(id,schedule_id,start_time,end_time,capacity)
      WITH RECURSIVE slots(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM slots WHERE n<11)
      SELECT {5201+12*i}+n,{4111+i},TIMESTAMPADD(MINUTE,15*n,'{day} 06:00:00'),TIMESTAMPADD(MINUTE,15*(n+1),'{day} 06:00:00'),1 FROM slots;
    """)
query("\n".join(sql+["COMMIT;"]))
print("Installed 50 demo entries and three fictional outpatient clinics for", day)
