"""Destructive checks are restricted to a disposable, labeled sandbox."""
import concurrent.futures
import subprocess
import threading
from check import container, check_schema, check_demo, query

label = subprocess.check_output(['docker','inspect','--format',
    '{{index .Config.Labels "carelink.test"}}',container],text=True).strip()
if container != 'carelink-yu-sql-check' or label != 'yu-db-check':
    raise SystemExit("Requires the isolated MySQL sandbox")
check_schema()
check_demo()

def denied(name, sql, code):
    query("START TRANSACTION; " + sql + "; ROLLBACK;", error=code)
    print('Rejected:', name, code)

denied("second default", """INSERT INTO user_patient_relation
    (id,user_id,patient_id,relation_type,is_default,status) VALUES(9991,1002,2002,'OTHER',1,'ACTIVE')""",1062)
denied("second SELF", """INSERT INTO user_patient_relation
    (id,user_id,patient_id,relation_type,status) VALUES(9992,1003,2001,'SELF','ACTIVE')""",1062)
denied("second primary department","UPDATE doctor_department SET is_primary=1 WHERE id=3102",1062)
denied("registration fee","UPDATE registration_level SET registration_fee=0 WHERE id=301",3819)
denied("overbooking","UPDATE schedule_slot SET booked_count=1,held_count=1 WHERE id=5001",3819)
denied("negative remaining","UPDATE schedule_slot SET held_count=-1 WHERE id=5001",3819)
denied("bad time range","UPDATE schedule SET end_time=start_time WHERE id=4101",3819)
denied("wrong line total","""INSERT INTO payment_order_item
    (id,order_id,item_type,item_name,unit_price,quantity,amount,source_id)
    VALUES(9993,9994,'DRUG_FEE','test',2.50,1.333,9.99,11)""",3819)

# Two clients contend for the one free slot. InnoDB rechecks the predicate after waiting.
barrier = threading.Barrier(2)
def compete(i):
    barrier.wait(timeout=5)
    return query("""START TRANSACTION;
        UPDATE schedule_slot SET booked_count=booked_count+1,version=version+1
        WHERE id=5001 AND status='OPEN' AND booked_count+held_count<capacity;
        SELECT ROW_COUNT(); DO SLEEP(0.3); COMMIT;""")
with concurrent.futures.ThreadPoolExecutor(2) as pool:
    results = sorted(pool.map(compete,range(2)))
if results!=['0','1'] or query("SELECT booked_count FROM schedule_slot WHERE id=5001")!='1':
    raise RuntimeError(results)
print("Race PASS: one of two clients obtained the last slot")
query("UPDATE schedule_slot SET booked_count=0,version=version+1 WHERE id=5001")

booking = """
UPDATE schedule_slot SET booked_count=booked_count+1 WHERE id=5001 AND booked_count+held_count<capacity;
INSERT INTO registration_order (id,order_no,idempotency_key,user_id,patient_id,patient_name,
    doctor_id,doctor_name,department_id,department_name,schedule_id,slot_id,room_id,room_name,
    shift_period_id,registration_level_id,registration_level_name,registration_fee,visit_date,start_time,end_time,queue_no)
SELECT 6001,'R6001','Key1',1002,2001,'demo',3001,'doc',201,'dept',4101,5001,401,'room',501,
       301,'level',10,DATE(start_time + INTERVAL 8 HOUR),start_time,end_time,1 FROM schedule_slot WHERE id=5001;
INSERT INTO payment_order (id,pay_order_no,biz_type,biz_order_no,user_id,patient_id,title,amount)
VALUES (7001,'P7001','REGISTRATION','R6001',1002,2001,'test',10);
INSERT INTO payment_order_item (id,order_id,item_type,item_name,unit_price,quantity,amount,source_id)
VALUES(7101,7001,'REGISTRATION_FEE','level',10,1,10,301);
UPDATE registration_order SET pay_order_no='P7001' WHERE id=6001;
"""
query("START TRANSACTION; "+booking+" ROLLBACK;")
if query("SELECT (SELECT COUNT(*) FROM registration_order),(SELECT COUNT(*) FROM payment_order),booked_count FROM schedule_slot WHERE id=5001")!='0\t0\t0':
    raise RuntimeError("Rollback failed")
print("Rollback PASS: slot, booking and payment")
query("START TRANSACTION; "+booking+" COMMIT;")
denied('duplicate registration',booking.split('INSERT INTO payment_order (')[0].replace("6001","6002").replace("end_time,1 FROM","end_time,2 FROM"),1062)
denied('duplicate billing',"""INSERT INTO payment_order (id,pay_order_no,biz_type,biz_order_no,user_id,patient_id,title,amount)
VALUES(7002,'P7002','REGISTRATION','R6001',1002,2001,'dup',10)""",1062)
pay = """INSERT INTO payment_transaction (id,transaction_no,order_id,amount,paid_at)
VALUES (7201,'T7201',7001,10,UTC_TIMESTAMP(3));"""
query("START TRANSACTION; "+pay+"""
UPDATE payment_order SET status='PAID',paid_amount=10,paid_at=UTC_TIMESTAMP(3) WHERE id=7001;
UPDATE registration_order SET status='RESERVED',pay_status='PAID',paid_at=UTC_TIMESTAMP(3) WHERE id=6001;
COMMIT;""")
denied('duplicate payment',pay.rstrip(';').replace('7201','7202'),1062)
refund = """INSERT INTO refund_record
    (id,refund_no,order_id,transaction_id,refund_amount,reason_code,applied_by,refunded_at)
VALUES (7301,'F7301',7001,7201,10,'REG_CANCEL',1002,UTC_TIMESTAMP(3));"""
query("START TRANSACTION; "+refund+"""
UPDATE payment_transaction SET status='REFUNDED' WHERE id=7201;
UPDATE payment_order SET status='REFUNDED',refunded_amount=10 WHERE id=7001;
UPDATE registration_order SET status='CANCELLED',pay_status='REFUNDED',refund_no='F7301',
    cancelled_at=UTC_TIMESTAMP(3),refunded_at=UTC_TIMESTAMP(3) WHERE id=6001;
UPDATE schedule_slot SET booked_count=booked_count-1 WHERE id=5001;
COMMIT;""")
denied('duplicate refund',refund.rstrip(';').replace('7301','7302'),1062)
if query("""SELECT COUNT(*) FROM registration_order r
    JOIN payment_order p ON p.pay_order_no=r.pay_order_no AND r.order_no=p.biz_order_no
    JOIN payment_transaction t ON t.order_id=p.id JOIN refund_record f ON f.transaction_id=t.id
    JOIN schedule_slot s ON s.id=r.slot_id
    WHERE r.status='CANCELLED' AND p.status='REFUNDED' AND f.refund_amount=p.paid_amount
    AND t.status='REFUNDED' AND s.booked_count=0""") != "1":
    raise RuntimeError("Refund mismatch")
print("PASS: booking, billing, payment, refund and release")
