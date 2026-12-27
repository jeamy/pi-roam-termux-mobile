"""pair.sh and the tunnel's rules against a real sshd on loopback, in a home of its own."""
import getpass, os, pathlib, shutil, socket, subprocess, tempfile, time, unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
SCRIPT = (ROOT / 'android/app/src/main/assets/pair.sh').read_text()
SSHD = shutil.which('sshd') or '/usr/sbin/sshd'


def free_port():
    with socket.socket() as s:
        s.bind(('127.0.0.1', 0))
        return s.getsockname()[1]


def open_port(port):
    with socket.socket() as s:
        s.settimeout(1)
        return s.connect_ex(('127.0.0.1', port)) == 0


@unittest.skipUnless(pathlib.Path(SSHD).exists(), 'no sshd')
class Pair(unittest.TestCase):
    def setUp(self):
        self.dir = pathlib.Path(tempfile.mkdtemp(prefix='pair'))
        self.home, self.back, self.children = self.dir / 'home', free_port(), []
        (self.home / '.ssh').mkdir(parents=True)
        for name in ['host', 'phone', 'phonehost', 'other']:
            subprocess.run(['ssh-keygen', '-q', '-t', 'ed25519', '-N', '', '-f', self.dir / name], check=True)
        (self.home / '.ssh/authorized_keys').write_text('ssh-ed25519 AAAAother someone')  # no newline at its end
        (self.home / '.ssh/config').write_text('User global\nHost old\n\tPort 1\n')

    def tearDown(self):
        for child in self.children:
            child.kill()
            child.wait()
        shutil.rmtree(self.dir)

    def pub(self, name):
        return ' '.join((self.dir / f'{name}.pub').read_text().split()[:2])

    def pair(self, name='testphone-a', phone='phone', check=True):
        # the tests must not take the port a real phone may be using here
        script = SCRIPT.replace('timeout 3', 'timeout 0.3').replace('back=8022', f'back={self.back}').replace('for roam in pi-roam "$HOME/.local/bin/pi-roam"', 'for roam in none')
        values = f"phone_name='{name}'\nphone_key='{self.pub(phone)} pi-roam-phone'\nphone_user='u0_a1'\nphone_host='{self.pub('phonehost')}'\n"
        return subprocess.run(['sh', '-s'], input=values + script, text=True, capture_output=True, check=check,
                              env={**os.environ, 'HOME': str(self.home)}).stdout

    def serve(self):
        self.port = free_port()
        # the forced command runs with the account's real home: point it at the test's
        keys = (self.home / '.ssh/authorized_keys').read_text().replace('sh .ssh/', f'HOME={self.home} sh {self.home}/.ssh/')
        (self.dir / 'keys').write_text(keys)
        (self.dir / 'sshd').write_text(f'ListenAddress 127.0.0.1\nPort {self.port}\nHostKey {self.dir}/host\nPidFile none\n'
                                       f'AuthorizedKeysFile {self.dir}/keys\nStrictModes no\nUsePAM no\nPasswordAuthentication no\n')
        self.children.append(subprocess.Popen([SSHD, '-D', '-e', '-f', self.dir / 'sshd'], stderr=subprocess.DEVNULL))
        for _ in range(50):
            if open_port(self.port):
                return
            time.sleep(.1)

    def ssh(self, *arguments):
        return ['ssh', '-F', '/dev/null', '-T', '-i', str(self.dir / 'phone'), '-p', str(self.port), '-o', 'IdentitiesOnly=yes',
                '-o', 'BatchMode=yes', '-o', 'StrictHostKeyChecking=no', '-o', 'UserKnownHostsFile=/dev/null', '-o', 'LogLevel=ERROR',
                '-o', 'ExitOnForwardFailure=yes', *arguments]

    def hold(self, *forwards):
        child = subprocess.Popen(self.ssh(*forwards, f'{getpass.getuser()}@127.0.0.1', 'hold'), stdin=subprocess.PIPE,
                                 stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        self.children.append(child)
        self.addCleanup(child.stderr.close)
        self.addCleanup(child.stdin.close)
        time.sleep(1.5)
        return child

    def test_files(self):
        first = self.pair()
        self.assertRegex(first, rf'^PAIRED 8799 {self.back} ssh-ed25519 \S+ pi-roam@')
        self.assertEqual(self.pair(), first, 'pairing again keeps the key')
        lines = (self.home / '.ssh/authorized_keys').read_text().splitlines()
        self.assertEqual(lines[0], 'ssh-ed25519 AAAAother someone')
        self.assertEqual(len(lines), 2)
        self.assertEqual((self.home / '.ssh/config').read_text().count('Include'), 1)
        shown = lambda host: subprocess.check_output(['ssh', '-G', '-F', self.dir / 'config', host], text=True)
        (self.dir / 'config').write_text((self.home / '.ssh/config').read_text().replace('~', str(self.home)))
        conf = self.home / '.ssh/pi-roam-phones/testphone-a.conf'
        conf.write_text(conf.read_text().replace('~', str(self.home)))
        self.assertIn('user u0_a1\n', shown('testphone-a'))
        self.assertIn('user global\n', shown('elsewhere'), 'options before the first Host still count everywhere')

    def test_names_and_ports(self):
        first = self.pair().split()
        folder = self.home / '.ssh/pi-roam-phones'
        renamed = self.pair('testphone-b').split()
        self.assertEqual(renamed, first, 'another name keeps key and port')
        self.assertEqual(sorted(f.name for f in folder.iterdir()),
                         ['testphone-b', 'testphone-b.conf', 'testphone-b.known', 'testphone-b.pub', 'tunnel.sh'])
        with self.assertRaises(subprocess.CalledProcessError) as refused:
            self.pair('testphone-b', 'other')
        self.assertEqual((refused.exception.returncode, refused.exception.stdout), (3, 'NAME_TAKEN\n'))
        second = self.pair('testphone-a', 'other').split()
        self.assertNotEqual(second[2:5], first[2:5])
        self.assertEqual(len((self.home / '.ssh/authorized_keys').read_text().splitlines()), 3)

    def test_a_name_of_the_config_is_refused(self):
        (self.home / '.ssh/config').write_text('Host mine\n\tHostName 10.0.0.1\n')
        with self.assertRaises(subprocess.CalledProcessError) as refused:
            self.pair('mine')
        self.assertEqual(refused.exception.stdout, 'NAME_TAKEN\n')

    def test_any_meaning_of_a_name_counts(self):
        config = self.home / '.ssh/config'
        for text, name in [('Host mine\n\tUser carla\n\tPort 2222\n', 'mine'), ('Host box-*\n\tUser carla\n', 'box-1'), ('', 'localhost')]:
            config.write_text(text)
            result = self.pair(name, check=False)
            self.assertEqual((result, config.read_text()), ('NAME_TAKEN\n', text))
        config.write_text('Host *\n\tUser everywhere\n')
        self.assertIn('PAIRED', self.pair('testphone-a'), 'options for every host say nothing about a name')

    def test_an_earlier_pairing_moves(self):
        ssh = self.home / '.ssh'
        for part, text in {'': 'KEY', '.pub': 'ssh-ed25519 PUB me', '.sh': 'x', '.conf': f'Host pi-roam-phone\n\tPort {self.back}\n'}.items():
            (ssh / f'pi-roam-phone{part}').write_text(text)
        (ssh / 'config').write_text('Include ~/.ssh/pi-roam-phone.conf\n\nHost old\n\tPort 1\n')
        (ssh / 'authorized_keys').write_text(f'command="sh .ssh/pi-roam-phone.sh" {self.pub("phone")} p\n')
        self.assertEqual(self.pair('testphone-c').split()[1:5], ['8799', str(self.back), 'ssh-ed25519', 'PUB'])
        self.assertEqual((ssh / 'config').read_text(), 'Include ~/.ssh/pi-roam-phones/*.conf\n\nHost old\n\tPort 1\n')
        self.assertEqual(sorted(f.name for f in ssh.iterdir()), ['authorized_keys', 'config', 'pi-roam-phones'])

    def test_a_refused_name_leaves_an_earlier_pairing(self):
        ssh = self.home / '.ssh'
        before = {'pi-roam-phone': 'KEY', 'pi-roam-phone.sh': 'x', 'pi-roam-phone.conf': f'Host pi-roam-phone\n\tPort {self.back}\n',
                  'config': 'Include ~/.ssh/pi-roam-phone.conf\n\nHost mine\n\tPort 1\n',
                  'authorized_keys': f'command="sh .ssh/pi-roam-phone.sh" {self.pub("phone")} p\n'}
        for file, text in before.items():
            (ssh / file).write_text(text)
        self.assertEqual(self.pair('mine', check=False), 'NAME_TAKEN\n')
        self.assertEqual({f.name: f.read_text() for f in ssh.iterdir() if f.is_file()}, before)
        self.assertIn('PAIRED', self.pair('pi-roam-phone'), 'the same name stays possible')

    def test_the_key_may_only_hold_the_tunnel(self):
        self.pair()
        self.serve()
        run = lambda *a: subprocess.run(self.ssh(f'{getpass.getuser()}@127.0.0.1', *a), stdin=subprocess.DEVNULL, capture_output=True, text=True)
        self.assertEqual((run('echo', 'in').returncode, run('echo', 'in').stdout), (1, ''))
        self.assertEqual(run().returncode, 1)
        other = self.hold('-R', f'127.0.0.1:{free_port()}:127.0.0.1:1')
        self.assertIsNotNone(other.poll(), 'another port may not be opened')

    def test_a_dead_tunnel_is_freed(self):
        self.pair()
        self.serve()
        way = ['-R', f'127.0.0.1:{self.back}:127.0.0.1:{self.port}']
        first = self.hold(*way)
        self.assertIsNone(first.poll())
        self.assertTrue(open_port(self.back))
        first.send_signal(19)  # stopped: as a phone that lost its network
        self.assertIsNotNone(self.hold(*way).poll(), 'its port is still taken')
        subprocess.run(self.ssh(f'{getpass.getuser()}@127.0.0.1', 'free'), stdin=subprocess.DEVNULL, check=True)
        time.sleep(.5)
        self.assertIsNone(self.hold(*way).poll(), 'the next one gets it')


if __name__ == '__main__':
    unittest.main()
