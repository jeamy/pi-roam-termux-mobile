# Runs once on the machine the phone pairs with, as its user, over a password sign-in (Ssh.pair puts the values first:
# phone_key, the phone's public key; phone_user, the account of its sshd; phone_host, its host key).
# Makes in ~/.ssh: a line in authorized_keys, pi-roam-phone.sh (all that line's key may run), a key for the way back,
# and the host pi-roam-phone for ssh and Pi Roam. Running it again replaces what it made.
set -eu
umask 077
cd "$HOME"
mkdir -p .ssh

link=
for roam in pi-roam "$HOME/.local/bin/pi-roam"; do
	command -v "$roam" >/dev/null 2>&1 || continue
	link=$("$roam" login --link 2>/dev/null </dev/null | grep -Eo 'http://127\.0\.0\.1:[0-9]+/_pi-roam/sign-in/owner/#[A-Za-z0-9_-]+' | tail -n 1) || link=
	break
done
port=$(printf '%s\n' "$link" | sed -n 's#^http://127\.0\.0\.1:\([0-9]*\)/.*#\1#p')
port=${port:-8799}

cat > .ssh/pi-roam-phone.sh <<'EOF'
# What the paired phone's key may run (made by the Pi Roam app): hold its tunnel open, or end its last one, whose
# port stays taken when the phone changed networks.
kept="$HOME/.ssh/pi-roam-phone.pid"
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

[ -f .ssh/pi-roam-phone ] || ssh-keygen -q -t ed25519 -N '' -C "pi-roam@$(uname -n)" -f .ssh/pi-roam-phone </dev/null
printf 'pi-roam-phone %s\n' "$phone_host" > .ssh/pi-roam-phone.known
cat > .ssh/pi-roam-phone.conf <<EOF
# Made by the Pi Roam app: the paired phone, reached back through its own connection
Host pi-roam-phone
	HostName 127.0.0.1
	Port 8022
	User $phone_user
	HostKeyAlias pi-roam-phone
	UserKnownHostsFile ~/.ssh/pi-roam-phone.known
	IdentityFile ~/.ssh/pi-roam-phone
	IdentitiesOnly yes
EOF

# first, as ssh takes the first value it finds; written into the files, which may be links
include='Include ~/.ssh/pi-roam-phone.conf'
touch .ssh/config .ssh/authorized_keys
if ! grep -qxF "$include" .ssh/config; then
	{ printf '%s\n\n' "$include"; cat .ssh/config; } > .ssh/pi-roam-phone.tmp
	cat .ssh/pi-roam-phone.tmp > .ssh/config
fi
key=$(printf '%s\n' "$phone_key" | cut -d ' ' -f 2)
{
	grep -vF "$key" .ssh/authorized_keys || true
	printf 'restrict,command="sh .ssh/pi-roam-phone.sh",port-forwarding,permitopen="127.0.0.1:%s",permitlisten="127.0.0.1:8022" %s\n' "$port" "$phone_key"
} > .ssh/pi-roam-phone.tmp
cat .ssh/pi-roam-phone.tmp > .ssh/authorized_keys
rm -f .ssh/pi-roam-phone.tmp

printf 'PAIRED %s %s\n' "$port" "$(cat .ssh/pi-roam-phone.pub)"
[ -z "$link" ] || printf 'LINK %s\n' "$link"
