#!/usr/bin/env bash
# Run as root from the reviewed deploy/yu directory. Argument is the dedicated SSH public key file.
set -euo pipefail
umask 077
[[ $EUID == 0 ]]
key=$(tr -d '\r' < "$1")
[[ $key =~ ^ssh-ed25519\ [a-zA-Z0-9+/=]+\ github-yu-test$ ]]
ssh-keygen -lf "$1" >/dev/null
dir=/opt/carelink/apps/yu
install -d -m 700 "$dir"
for file in compose.yaml smoke.py release.sh; do
    install -m 600 "$file" "$dir/$file"
done
chmod 700 "$dir/release.sh"
for file in mysql_app redis_pass demo_accounts.tsv nacos_yu; do
    test -s "/opt/carelink/secrets/$file"
done
jwt=/opt/carelink/secrets/jwt_key
[[ -e $jwt ]] || openssl rand -base64 48 > "$jwt"
for service in shen_token li_token; do
    token="/opt/carelink/secrets/$service"
    [[ -e $token ]] || openssl rand -hex 32 > "$token"
done
install -d -o 10001 -g 10001 -m 700 /opt/carelink/uploads/yu
user=carelink-deploy
if ! id "$user" >/dev/null 2>&1; then
    useradd -m -s /bin/bash "$user"
fi
[[ $(id -Gn "$user") == "$user" ]]
home="/home/$user"
[[ $(getent passwd "$user" | cut -d: -f6) == "$home" ]]
chown root:root "$home"
chmod 755 "$home"
install -d -o root -g root -m 755 "$home/.ssh"
echo "$user ALL=(root) NOPASSWD: $dir/release.sh \"\"" > "$dir/sudoers"
visudo -cf "$dir/sudoers"
install -m 440 "$dir/sudoers" /etc/sudoers.d/carelink-yu
printf 'restrict,command="/usr/bin/sudo -n %s/release.sh" %s\n' "$dir" "$key" > "$home/.ssh/authorized_keys"
chmod 644 "$home/.ssh/authorized_keys"
