"""Local CareLink MySQL setup. Requires Python 3.9+ and Docker with Linux containers."""
import argparse
import hashlib
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request

HERE = Path(__file__).resolve().parent
HOME = Path.home() / ".carelink" / "yu-dev"
MYSQL = "mysql:8.4.8"
JAVA = "eclipse-temurin:21-jre-jammy"
BUNDLES = {
    "org/flywaydb/flyway-commandline/11.7.2/flyway-commandline-11.7.2.tar.gz":
        "f5e336f524ab6234cc5bccf6719626f9f411ef1bbd845fe9e3df0321277e6756",
    "com/mysql/mysql-connector-j/9.7.0/mysql-connector-j-9.7.0.jar":
        "0353648eaa1c91e0f4020c959abf756bc866ffd583df22ae6b6f6e0cbd43eb44"
}


def docker(*args, **kwargs):
    return subprocess.run(["docker", *args], check=True, **kwargs)


def matches(path, digest):
    h = hashlib.sha256()
    with path.open("rb") as src:
        for chunk in iter(lambda: src.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest() == digest


def bundles(cache):
    cache.mkdir(parents=True, exist_ok=True)
    for artifact, digest in BUNDLES.items():
        dest = cache / Path(artifact).name
        if dest.exists() and matches(dest, digest):
            continue
        print("Fetching", dest.name, flush=True)
        with urllib.request.urlopen("https://repo.maven.apache.org/maven2/" + artifact, timeout=90) as src:
            with dest.with_suffix(".part").open("wb") as out:
                shutil.copyfileobj(src, out)
        if not matches(dest.with_suffix(".part"), digest):
            raise SystemExit(f"Checksum mismatch: {dest.name}")
        dest.with_suffix(".part").replace(dest)


def start(name, sandbox):
    existing = docker("ps", "-a", "--format", "{{.Names}}", capture_output=True, text=True).stdout.splitlines()
    if name in existing:
        if sandbox or docker("inspect", "-f", '{{index .Config.Labels "carelink.dev"}}', name,
                             capture_output=True, text=True).stdout.strip() != "yu-local":
            raise SystemExit(f"Container name in use: {name}. Refusing to replace it.")
        docker("start", name)
        return
    options = (["--network", "none", "--label", "carelink.test=yu-db-check",
                "--tmpfs", "/var/lib/mysql:rw,size=340m"] if sandbox else
               ["-p", "127.0.0.1:13307:3306", "--label", "carelink.dev=yu-local",
                "-v", "carelink-yu-dev-data:/var/lib/mysql"])
    if not sandbox:
        volumes = docker("volume","ls","-q",capture_output=True,text=True).stdout.splitlines()
        if "carelink-yu-dev-data" in volumes and not all((HOME/key).exists() for key in ("mysql_app","mysql_root")):
            raise SystemExit("Local data volume exists but credentials are missing. Restore the original files.")
    for key in ("mysql_app", "mysql_root"):
        path = HOME / key
        if not path.exists():
            with path.open("x", encoding="ascii") as f:
                f.write(secrets.token_hex(32))
        # The private directory is mode 0700. The MySQL container also reads these files as mysql.
        if os.name != "nt":
            path.chmod(0o444)
        options.extend(["-v", f"{path}:/run/secrets/{key}:ro"])
    docker("run", "-d", "--name", name, "--memory", "800m", *options,
           "-e", "MYSQL_ROOT_PASSWORD_FILE=/run/secrets/mysql_root",
           "-e", "MYSQL_USER=carelink_app", "-e", "MYSQL_PASSWORD_FILE=/run/secrets/mysql_app",
           "-e", "MYSQL_DATABASE=carelink_yu", "-e", "MYSQL_ROOT_HOST=localhost",
           MYSQL, "--default-time-zone=+00:00", "--mysqlx=OFF",
           "--innodb-buffer-pool-size=96M", "--innodb-redo-log-capacity=32M")


def migrate(name, cache):
    for _ in range(60):
        try:
            docker("exec",name,"sh","-ec",'MYSQL_PWD=$(cat /run/secrets/mysql_app) '
                   'mysql -h127.0.0.1 -ucarelink_app -Nse "SELECT 1" carelink_yu',capture_output=True)
            break
        except subprocess.CalledProcessError:
            time.sleep(2)
    else:
        raise SystemExit(f"MySQL did not become ready. Check docker logs {name}")
    docker("run","--rm","--memory","384m","--network",f"container:{name}",
           "-v",f"{cache}:/bundle:ro", "-v",f"{HERE / 'migration'}:/migrations:ro",
           "-v",f"{HOME / 'mysql_app'}:/run/secrets/mysql_app:ro",
           "-e","JAVA_TOOL_OPTIONS=-Xmx192m -XX:ActiveProcessorCount=2",
           "-e","FLYWAY_URL=jdbc:mysql://127.0.0.1:3306/carelink_yu?sslMode=REQUIRED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
           "-e","FLYWAY_USER=carelink_app", "-e","FLYWAY_LOCATIONS=filesystem:/migrations",
           "-e","FLYWAY_CLEAN_DISABLED=true","-e","FLYWAY_VALIDATE_MIGRATION_NAMING=true",
           "-e","FLYWAY_CREATE_SCHEMAS=false",JAVA,"sh","-ec","""
           cd /tmp
           tar xzf /bundle/flyway-commandline-11.7.2.tar.gz
           cp /bundle/mysql-connector-j-9.7.0.jar flyway-11.7.2/drivers/
           export FLYWAY_PASSWORD="$(cat /run/secrets/mysql_app)"
           ./flyway-11.7.2/flyway migrate
           ./flyway-11.7.2/flyway validate
           """)


def main():
    global HOME
    parser = argparse.ArgumentParser()
    parser.add_argument("--demo",action="store_true",help="Import fictional data once")
    parser.add_argument("--sandbox",action="store_true",help="Run tests on a disposable MySQL container")
    args = parser.parse_args()
    if not shutil.which("docker"):
        raise SystemExit("Start Docker Desktop with Linux containers and install the Docker CLI.")
    if args.demo or args.sandbox:
        try:
            import bcrypt
        except ImportError:
            raise SystemExit("Install demo support with python -m pip install bcrypt")
    cache = Path(os.getenv("CARELINK_CACHE", HOME / "tools")).resolve()
    if not args.sandbox:
        HOME.mkdir(mode=0o700, parents=True, exist_ok=True)
    bundles(cache)
    name = "carelink-yu-sql-check" if args.sandbox else "carelink-yu-dev"
    with tempfile.TemporaryDirectory(prefix="carelink-test-") as tmp:
        if args.sandbox:
            HOME = Path(tmp)
        start(name, args.sandbox)
        try:
            migrate(name, cache)
            env = dict(os.environ, MYSQL_CONTAINER=name)
            if args.demo or args.sandbox:
                subprocess.run([sys.executable, str(HERE / "demo/load_demo.py"), "--container",name,
                               "--credentials",str(HOME / "demo_accounts.tsv")],check=True)
            if args.sandbox:
                subprocess.run([sys.executable,"-B",str(HERE / "verify/smoke.py")],check=True,env=env)
            else:
                print("127.0.0.1:13307  carelink_yu  carelink_app")
                print("Local DB password file:", HOME / "mysql_app")
        finally:
            if args.sandbox:
                docker("stop",name)
                docker("rm","-v",name)


if __name__ == "__main__":
    main()
