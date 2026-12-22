"""Import fictional users and slots into a fresh CareLink training database."""
import argparse
import os
from pathlib import Path
import secrets
import subprocess

import bcrypt

parser = argparse.ArgumentParser()
parser.add_argument('--container', default='carelink-yu-dev')
parser.add_argument('--credentials', type=Path, required=True)
args = parser.parse_args()
file = args.credentials.expanduser().resolve()
if Path(__file__).resolve().parents[1] in file.parents or any((p/'.git').exists() for p in file.parents):
    raise SystemExit("Store credentials outside the repository.")
db = ['docker', 'exec', '-i', args.container, 'sh', '-ec',
      'export MYSQL_PWD="$(cat /run/secrets/mysql_app)"; '
      'exec mysql --default-character-set=utf8mb4 -h127.0.0.1 -ucarelink_app -BN carelink_yu']
def query(sql):
    return subprocess.run(db, input=sql.encode(), check=True, stdout=subprocess.PIPE).stdout.decode().strip()

if query("SELECT COUNT(*) FROM sys_user") != '0':
    raise SystemExit('Skipped: sys_user is not empty. No users or schedules were changed.')
if query("SELECT COUNT(*) FROM flyway_schema_history WHERE version='11' AND success=1") != '1':
    raise SystemExit('Complete migration V11 first.')
accounts = ['admin', 'patient', 'doctor', 'surgeon', 'exam', 'pharmacy', 'nurse']
file.parent.mkdir(parents=True, mode=0o700, exist_ok=True)
prefix = []
with os.fdopen(os.open(file, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), 'w', encoding='utf-8') as f:
    for name in accounts:
        passwd = secrets.token_urlsafe(18)
        hashed = bcrypt.hashpw(passwd.encode(), bcrypt.gensalt(rounds=12, prefix=b'2a')).decode('ascii')
        if not bcrypt.checkpw(passwd.encode(), hashed.encode()):
            raise SystemExit('BCrypt verification failed')
        f.write(f'demo_{name}\t{passwd}\n')
        prefix.append(f"SET @hash_demo_{name} = '{hashed}';")
sql = Path(__file__).with_name('demo_data.sql').read_text(encoding='utf-8')
print('Demo date and slots:', query('\n'.join(prefix) + '\n' + sql))
print('Credential file:', file)
