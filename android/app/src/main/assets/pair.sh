# Runs once on the machine the phone pairs with, as its user, over a password sign-in (Ssh.pair puts the values first:
# phone_name, what ssh and Pi Roam here call it; phone_key, its public key; phone_user, the account of its sshd;
# phone_host, its host key). Makes in ~/.ssh: a line in authorized_keys, an Include in config, and pi-roam-phones/ with
# tunnel.sh (all that line's key may run) and per phone <name>.conf and a key for the way back.
# Running it again for the same phone replaces what it made, also under another name; key and port stay.
set -eu
umask 077
cd "$HOME"
mkdir -p .ssh/pi-roam-phones
touch .ssh/config .ssh/authorized_keys
phones=.ssh/pi-roam-phones
key=$(printf '%s\n' "$phone_key" | cut -d ' ' -f 2)

# this phone's name so far; pairings before 0.4 were .ssh/pi-roam-phone*, for one phone
if [ -f .ssh/pi-roam-phone.conf ] && grep -F "$key" .ssh/authorized_keys | grep -qF pi-roam-phone.sh; then
	for part in '' .pub .known .pid; do
		[ ! -f ".ssh/pi-roam-phone$part" ] || mv ".ssh/pi-roam-phone$part" "$phones/pi-roam-phone$part"
	done
	{ printf '# phone %s\n' "$key"; cat .ssh/pi-roam-phone.conf; } > "$phones/pi-roam-phone.conf"
	rm -f .ssh/pi-roam-phone.conf .ssh/pi-roam-phone.sh
	grep -vxF 'Include ~/.ssh/pi-roam-phone.conf' .ssh/config > .ssh/pi-roam-phones/tmp || true
	cat .ssh/pi-roam-phones/tmp > .ssh/config
fi
before=$(grep -lxF "# phone $key" "$phones"/*.conf 2>/dev/null | head -n 1) || before=
old=${before##*/}
old=${old%.conf}

if [ "$old" != "$phone_name" ]; then
	# a name ssh here already gives a meaning would be taken over by ours
	meant=$(ssh -G -F "$HOME/.ssh/config" "$phone_name" </dev/null 2>/dev/null | sed -n 's/^hostname //p')
	if [ -e "$phones/$phone_name.conf" ] || [ "${meant:-$phone_name}" != "$phone_name" ]; then
		echo NAME_TAKEN
		exit 3
	fi
fi

back=
[ -z "$before" ] || back=$(sed -n 's/^[[:space:]]*Port //p' "$before")
if [ -z "$back" ]; then
	back=8022
	while grep -qx "[[:space:]]*Port $back" "$phones"/*.conf 2>/dev/null \
		|| { ss -ltn 2>/dev/null || netstat -an 2>/dev/null; } | grep -q "[:.]$back[[:space:]]"; do
		back=$((back + 1))
	done
fi
if [ -n "$before" ] && [ "$old" != "$phone_name" ]; then
	for part in '' .pub .known .pid; do
		[ ! -f "$phones/$old$part" ] || mv "$phones/$old$part" "$phones/$phone_name$part"
	done
	rm -f "$before"
fi

link=
for roam in pi-roam "$HOME/.local/bin/pi-roam"; do
	command -v "$roam" >/dev/null 2>&1 || continue
	link=$("$roam" 2>/dev/null </dev/null | grep -Eo 'http://127\.0\.0\.1:[0-9]+/_pi-roam/sign-in/owner/#[A-Za-z0-9_-]+' | tail -n 1) || link=
	break
done
port=$(printf '%s\n' "$link" | sed -n 's#^http://127\.0\.0\.1:\([0-9]*\)/.*#\1#p')
port=${port:-8799}

cat > "$phones/tunnel.sh" <<'EOF'
# What the key of the paired phone named $1 may run (made by the Pi Roam app): hold its tunnel open, or end its last one, whose
# port stays taken when the phone changed networks.
kept="$HOME/.ssh/pi-roam-phones/$1.pid"
started() { echo $(LC_ALL=C ps -o lstart= -p "$1" 2>/dev/null); } # unquoted: single spaces
case "${SSH_ORIGINAL_COMMAND:-}" in
hold)
	pid=$$
	while [ "$pid" -gt 1 ]; do
		case "$(ps -o comm= -p "$pid")" in *sshd*) break ;; esac
		pid=$(ps -o ppid= -p "$pid" | tr -d ' ')
	done
	printf '%s %s\n' "$pid" "$(started "$pid")" > "$kept"
	exec cat > /dev/null
	;;
free)
	read -r pid since < "$kept" || exit 0
	[ "$pid" -gt 1 ] && [ -n "$since" ] && [ "$(started "$pid")" = "$since" ] || exit 0
	case "$(ps -o comm= -p "$pid")" in *sshd*) kill "$pid" ;; esac
	;;
*) exit 1 ;;
esac
EOF

[ -f "$phones/$phone_name" ] || ssh-keygen -q -t ed25519 -N '' -C "pi-roam@$(uname -n)" -f "$phones/$phone_name" </dev/null
printf '%s %s\n' "$phone_name" "$phone_host" > "$phones/$phone_name.known"
cat > "$phones/$phone_name.conf" <<EOF
# phone $key
# Made by the Pi Roam app: a paired phone, reached back through its own connection
Host $phone_name
	HostName 127.0.0.1
	Port $back
	User $phone_user
	HostKeyAlias $phone_name
	UserKnownHostsFile ~/.ssh/pi-roam-phones/$phone_name.known
	IdentityFile ~/.ssh/pi-roam-phones/$phone_name
	IdentitiesOnly yes
EOF

# first, as ssh takes the first value it finds; written into the files, which may be links
include='Include ~/.ssh/pi-roam-phones/*.conf'
if ! grep -qxF "$include" .ssh/config; then
	{ printf '%s\n\n' "$include"; sed '/./,$!d' .ssh/config; } > "$phones/tmp"
	cat "$phones/tmp" > .ssh/config
fi
{
	grep -vF "$key" .ssh/authorized_keys || true
	printf 'restrict,command="sh .ssh/pi-roam-phones/tunnel.sh %s",port-forwarding,permitopen="127.0.0.1:%s",permitlisten="127.0.0.1:%s" %s\n' \
		"$phone_name" "$port" "$back" "$phone_key"
} > "$phones/tmp"
cat "$phones/tmp" > .ssh/authorized_keys
rm -f "$phones/tmp"

printf 'PAIRED %s %s %s\n' "$port" "$back" "$(cat "$phones/$phone_name.pub")"
[ -z "$link" ] || printf 'LINK %s\n' "$link"
