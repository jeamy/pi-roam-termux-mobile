#!/usr/bin/env python3
"""Builds the APK's payload: the Termux programs (runtime/termux.lock) and Pi Roam (runtime/package-lock.json) for
android/arm64, patched, as assets/payload.bin with its hash in assets/payload.sha256. Runs before every build; does
nothing while its inputs are unchanged and the payload is whole. Also assets/notices.txt: what is in it, under which license."""
import hashlib, json, os, pathlib, shutil, subprocess
import patches

ROOT = pathlib.Path(__file__).resolve().parent.parent
BUILD, RUNTIME = ROOT / 'build', ROOT / 'runtime'
ASSETS = ROOT / 'android/app/src/main/assets'
REPO = 'https://packages-cf.termux.dev/apt/termux-main/'
INPUTS = [RUNTIME / 'termux.lock', RUNTIME / 'package.json', RUNTIME / 'package-lock.json',
          ROOT / 'scripts/patches.py', pathlib.Path(__file__).resolve()]


def sha(path):
    with open(path, 'rb') as file:
        return hashlib.file_digest(file, 'sha256').hexdigest()


def run(*command, **options):
    subprocess.run([str(part) for part in command], check=True, **options)


def packages():
    debs = BUILD / 'debs'
    debs.mkdir(parents=True, exist_ok=True)
    for line in (RUNTIME / 'termux.lock').read_text().splitlines():
        if line.startswith('#') or not line.strip():
            continue
        digest, name = line.split()
        deb = debs / pathlib.Path(name).name
        if not deb.exists():
            print('fetching', deb.name)
            partial = deb.with_suffix('.tmp')
            run('curl', '-fsS', '--retry', '3', '-o', partial, REPO + name)
            partial.rename(deb)
        if sha(deb) != digest:
            raise SystemExit(f'{deb.name}: wrong SHA-256')
        yield deb


def termux(stage):
    root = BUILD / 'root'
    shutil.rmtree(root, ignore_errors=True)
    root.mkdir(parents=True)
    for deb in packages():
        member = next(m for m in subprocess.check_output(['ar', 't', deb], text=True).split() if m.startswith('data.tar'))
        kind = {'.xz': '-J', '.zst': '--zstd', '.gz': '-z'}[pathlib.Path(member).suffix]
        data = subprocess.Popen(['ar', 'p', deb, member], stdout=subprocess.PIPE)
        run('tar', '-x', kind, '-C', root, stdin=data.stdout)
        if data.wait() != 0:
            raise SystemExit(f'{deb.name}: could not be read')
    usr = stage / 'usr'
    shutil.move(root / 'data/data/com.termux/files/usr', usr)
    keep_licenses(usr / 'share/doc')
    for unused in ['include', 'share/man', 'share/info', 'libexec/installed-tests',
                   'lib/node_modules/npm/docs', 'lib/node_modules/npm/man']:
        shutil.rmtree(usr / unused, ignore_errors=True)
    patches.patch_termux(usr)


def keep_licenses(docs):
    for path in sorted(docs.rglob('*'), reverse=True):
        if path.is_dir() and not path.is_symlink():
            if not any(path.iterdir()):
                path.rmdir()
        elif not path.name.upper().startswith(('COPYRIGHT', 'COPYING', 'LICENSE', 'NOTICE')):
            path.unlink()


def notices(stage):
    """The list the app shows; the texts themselves are in the payload."""
    termux_packages = []
    for line in (RUNTIME / 'termux.lock').read_text().splitlines():
        if not line.startswith('#'):
            name, version = pathlib.Path(line.split()[1]).name.split('_')[:2]
            termux_packages.append(f'{name} {version}')
    modules = set()
    for manifest in (stage / 'app/node_modules').rglob('package.json'):
        if manifest.parent.parent.name != 'node_modules' and not manifest.parent.parent.name.startswith('@'):
            continue
        data = json.loads(manifest.read_text())
        if 'name' in data and 'version' in data:
            said = data.get('license', 'see its folder')
            modules.add(f"{data['name']} {data['version']} ({said if isinstance(said, str) else said.get('type', 'see its folder')})")
    (ASSETS / 'notices.txt').write_text(
        'This app: MIT, https://github.com/jeamy/pi-roam-termux-mobile\n\n'
        'It carries programs of others, each under its own license.\n\n'
        'TERMUX PACKAGES\nBuilt by the Termux project. Sources and build recipes: https://github.com/termux/termux-packages\n'
        'License texts on the phone: usr/share/doc/<package> and usr/share/LICENSES. Several, bash and git among them, are under\n'
        'the GNU GPL. Changed for this app: a few compiled-in paths and shebangs (scripts/patches.py in its repository).\n\n'
        + '\n'.join(sorted(termux_packages)) + '\n\n'
        'NODE PACKAGES\nSources: https://www.npmjs.com/package/<name>. License texts: app/node_modules/<name>. Changed: Pi Roam\'s check of\n'
        'folder owners (scripts/patches.py).\n\n' + '\n'.join(sorted(modules)) + '\n')


def roam(stage):
    app = stage / 'app'
    app.mkdir()
    for name in ['package.json', 'package-lock.json']:
        shutil.copy(RUNTIME / name, app)
    run('npm', 'ci', '--ignore-scripts', '--omit=dev', '--os=android', '--cpu=arm64', '--no-audit', '--no-fund', cwd=app)
    packages_dir = app / 'node_modules'
    for daemon in (packages_dir / '@earendil-works/pi-env/bin').iterdir():
        if daemon.name != 'pi-env-android-arm64':
            shutil.rmtree(daemon)
    for needed in ['@esbuild/android-arm64/bin/esbuild', '@earendil-works/pi-env/bin/pi-env-android-arm64/pi-env']:
        if not (packages_dir / needed).is_file():
            raise SystemExit(f'missing for android/arm64: {needed}')
    patches.patch_roam(packages_dir / '@earendil-works/pi-roam')
    # 36 MB for debuggers; the type declarations stay, as writing a plugin on the phone needs them
    for source_map in packages_dir.rglob('*.map'):
        source_map.unlink()


def fresh(payload, stamp, last, inputs):
    """The last build had these inputs, and its payload is still what it was."""
    return (payload.exists() and stamp.exists() and last.exists() and last.read_text() == inputs
            and stamp.read_text().strip() == sha(payload))


def main():
    inputs = hashlib.sha256(''.join(sha(path) for path in INPUTS).encode()).hexdigest()
    payload, stamp, last = ASSETS / 'payload.bin', ASSETS / 'payload.sha256', BUILD / 'inputs'
    if fresh(payload, stamp, last, inputs) and (ASSETS / 'notices.txt').exists():
        return print('runtime payload is up to date')
    ASSETS.mkdir(parents=True, exist_ok=True)
    stage = BUILD / 'stage'
    shutil.rmtree(stage, ignore_errors=True)
    stage.mkdir(parents=True)
    termux(stage)
    roam(stage)
    notices(stage)
    partial = BUILD / 'payload.tmp'
    # hard links as copies: an app may not make hard links
    run('tar', '--sort=name', '--mtime=@0', '--owner=0', '--group=0', '--numeric-owner', '--hard-dereference',
        '-C', stage, '-czf', partial, 'usr', 'app', env={**os.environ, 'GZIP': '-n'})
    shutil.move(partial, payload)
    stamp.write_text(sha(payload) + '\n')
    last.write_text(inputs)
    print(f'payload.bin: {payload.stat().st_size / 1e6:.0f} MB')


if __name__ == '__main__':
    main()
