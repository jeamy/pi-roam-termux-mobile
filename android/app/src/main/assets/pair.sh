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
old= before= legacy=
if [ -f .ssh/pi-roam-phone.conf ] && grep -F "$key" .ssh/authorized_keys | grep -qF pi-roam-phone.sh; then
	old=pi-roam-phone before=.ssh/pi-roam-phone.conf legacy=.ssh/
else
	before=$(grep -lxF "# phone $key" "$phones"/*.conf 2>/dev/null | head -n 1) || before=
	old=${before##*/}
	old=${old%.conf}
fi

# Nothing is changed before the name is known to be free: ours would take over one that means something to ssh here, by
# its config (any option another name doesn't get), an earlier connection or the network.
meaning() {
	ssh -G -F "$HOME/.ssh/config" "$1" </dev/null 2>/dev/null | sed "s/$1/NAME/g"
	ssh-keygen -F "$1" -f "$HOME/.ssh/known_hosts" >/dev/null 2>&1 && echo known
	timeout 3 getent hosts "$1" >/dev/null 2>&1 && echo resolves
	return 0
}
if [ "$old" != "$phone_name" ]; then
	if [ -e "$phones/$phone_name.conf" ] || [ "$(meaning "$phone_name")" != "$(meaning "no-such-host-$$")" ]; then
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
# copies: what the pairing so far needs goes last, once the new one stands
if [ -n "$old" ] && [ "$legacy$old" != "$phone_name" ]; then
	for part in '' .pub .known .pid; do
		[ ! -f "${before%.conf}$part" ] || cp -p "${before%.conf}$part" "$phones/$phone_name$part"
	done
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
{
	printf '%s\n\n' "$include"
	grep -vxF -e "$include" -e 'Include ~/.ssh/pi-roam-phone.conf' .ssh/config | sed '/./,$!d' || true
} > "$phones/tmp"
cmp -s "$phones/tmp" .ssh/config || cat "$phones/tmp" > .ssh/config
{
	grep -vF "$key" .ssh/authorized_keys || true
	printf 'restrict,command="sh .ssh/pi-roam-phones/tunnel.sh %s",port-forwarding,permitopen="127.0.0.1:%s",permitlisten="127.0.0.1:%s" %s\n' \
		"$phone_name" "$port" "$back" "$phone_key"
} > "$phones/tmp"
cat "$phones/tmp" > .ssh/authorized_keys
rm -f "$phones/tmp"
if [ -n "$legacy" ]; then
	rm -f .ssh/pi-roam-phone .ssh/pi-roam-phone.pub .ssh/pi-roam-phone.known .ssh/pi-roam-phone.pid .ssh/pi-roam-phone.conf .ssh/pi-roam-phone.sh
elif [ -n "$old" ] && [ "$old" != "$phone_name" ]; then
	rm -f "$phones/$old" "$phones/$old.pub" "$phones/$old.known" "$phones/$old.pid" "$phones/$old.conf"
fi

printf 'PAIRED %s %s %s\n' "$port" "$back" "$(cat "$phones/$phone_name.pub")"
[ -z "$link" ] || printf 'LINK %s\n' "$link"
