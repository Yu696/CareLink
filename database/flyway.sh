#!/usr/bin/env bash
# Runs on the Docker host. The database password stays in the MySQL container's secret file.
set -euo pipefail
cd "$(dirname "$0")"
action=${1:-info}
case "$action" in info|validate|migrate) ;; *) echo "Use info, validate or migrate" >&2; exit 2;; esac
container=${MYSQL_CONTAINER:-carelink-mysql-1}
tools=${CARELINK_TOOLS:-/opt/carelink/tools}
flyway="$tools/flyway-11.7.2"
test -x "$flyway/flyway"
test -f "$flyway/drivers/mysql-connector-j-9.7.0.jar"
docker exec "$container" cat /run/secrets/mysql_app |
  docker run --rm -i --pull never --memory 384m --network "container:$container" \
  -v "$flyway:/flyway:ro" -v "$PWD/migration:/migrations:ro" \
  -e JAVA_TOOL_OPTIONS="-Xmx192m -XX:ActiveProcessorCount=2" \
  -e FLYWAY_URL="jdbc:mysql://127.0.0.1:3306/carelink_yu?sslMode=REQUIRED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true" \
  -e FLYWAY_USER=carelink_app -e FLYWAY_LOCATIONS=filesystem:/migrations \
  -e FLYWAY_CLEAN_DISABLED=true -e FLYWAY_VALIDATE_MIGRATION_NAMING=true \
  -e FLYWAY_CREATE_SCHEMAS=false -e FLYWAY_CONNECT_RETRIES=2 \
  eclipse-temurin:21-jre-jammy sh -ec '
    read -r FLYWAY_PASSWORD
    export FLYWAY_PASSWORD
    exec /flyway/flyway "$1"
  ' sh "$action"
