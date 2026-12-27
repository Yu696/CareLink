#!/usr/bin/env bash
# Install as a root-owned forced command. Never evaluate input as shell code.
set -euo pipefail
umask 077
cd /opt/carelink/apps/yu
exec 9>release.lock
flock -n 9 || { echo "Another release is active"; exit 1; }
work=$(mktemp -d /run/carelink-yu.XXXXXXXX)
trap 'rm -rf -- "$work"' EXIT
export DOCKER_CONFIG="$work"

read_field() { IFS= read -r -t 15 -n 4096 "$1"; }
fetch() {
    local sha yu gateway web actor token service digest ref
    read_field sha
    [[ $sha =~ ^[0-9a-f]{40}$ ]] || exit 2
    read_field yu
    read_field gateway
    read_field web
    read_field actor
    read_field token
    [[ $actor =~ ^[a-zA-Z0-9-]{1,39}$ && -n $token ]] || exit 2
    printf '%s' "$token" | timeout 30 docker login ghcr.io -u "$actor" --password-stdin
    unset token
    echo "REVISION=$sha" > "$work/release"
    for service in yu gateway web; do
        digest=${!service}
        [[ $digest =~ ^sha256:[a-f0-9]{64}$ ]] || exit 2
        ref="ghcr.io/yu696/carelink-$service@$digest"
        echo "Pulling $service image"
        timeout 270 docker pull -q "$ref"
        [[ $(docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$ref") == "$sha" ]] || exit 2
        echo "${service^^}_IMAGE=$ref" >> "$work/release"
    done
    docker logout ghcr.io
}

case ${1:-} in
    '') fetch ;;
    --rollback) cp previous.env "$work/release" ;;
    *) exit 2 ;;
esac
exec </dev/null
for name in mysql_app redis_pass nacos_yu jwt_key shen_token li_token; do
    test -s "/opt/carelink/secrets/$name"
done
export MYSQL_PASSWORD REDIS_PASSWORD NACOS_YU JWT_KEY SHEN_TOKEN LI_TOKEN DEEPSEEK_API_KEY DISCOVERY_PREFIX
MYSQL_PASSWORD=$(cat ../../secrets/mysql_app)
REDIS_PASSWORD=$(cat ../../secrets/redis_pass)
NACOS_YU=$(cat ../../secrets/nacos_yu)
JWT_KEY=$(cat ../../secrets/jwt_key)
SHEN_TOKEN=$(cat ../../secrets/shen_token)
LI_TOKEN=$(cat ../../secrets/li_token)
DEEPSEEK_API_KEY=
export SHEN_GRANT_KEY=
if [[ -s ../../secrets/shen_grant_key ]]; then
    SHEN_GRANT_KEY=$(cat ../../secrets/shen_grant_key)
fi
if [[ -s ../../secrets/deepseek_api_key ]]; then
    DEEPSEEK_API_KEY=$(cat ../../secrets/deepseek_api_key)
fi
subnet=$(docker network inspect carelink_discovery -f '{{(index .IPAM.Config 0).Subnet}}')
DISCOVERY_PREFIX=$(python3 -c 'import ipaddress,sys; n=ipaddress.ip_network(sys.argv[1]); print(".".join(str(n.network_address).split(".")[:n.prefixlen//8])+".")' "$subnet")

compose() {
    local env_file=$1
    shift
    docker compose --env-file "$env_file" -p carelink-yu -f compose.yaml "$@"
}
compose "$work/release" config -q
test -s ../../secrets/demo_accounts.tsv
backup="../../backups/yu-$(date -u +%Y%m%dT%H%M%SZ)-$$.sql.gz"
docker exec carelink-mysql-1 sh -ec '
    export MYSQL_PWD=$(cat /run/secrets/mysql_root)
    exec mysqldump -uroot --single-transaction --no-tablespaces --set-gtid-purged=OFF --databases carelink_yu
' | gzip > "$backup.part"
gzip -t "$backup.part"
mv "$backup.part" "$backup"
echo "Database backup verified"

activate() {
    compose "$1" up -d --pull never && python3 smoke.py
}
if activate "$work/release"; then
    if [[ -f current.env ]] && ! cmp -s "$work/release" current.env; then
        cp current.env previous.env
    fi
    cp "$work/release" next.env
    mv next.env current.env
    head -1 current.env
    exit 0
fi
echo "Release failed. No automatic SQL restore." >&2
if [[ -f current.env ]]; then
    activate current.env || { echo "Rollback failed. Inspect Flyway and application logs." >&2; exit 1; }
    echo "Previous application version restored"
else
    compose "$work/release" stop
fi
exit 1
