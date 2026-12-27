"""The changes the APK's copies of Pi Roam and the Termux programs need on Android. Each one fails loudly when the code
it changes no longer looks as expected, so an update can't silently drop it."""
import pathlib, re

TERMUX = b'/data/data/com.termux/files/usr'
MARK = '/*android-system-folder*/'
DISTRUST = re.compile(r'(function distrust\w*\((\w+), ?(\w+), ?(\w+), ?(\w+)\) ?\{\s*'
                      r'if ?\(\4\.kind ?=== ?"unchecked"\)\s*return(?: undefined| void 0)?;)')


def trust_system_folders(source):
    """Android's /data and /data/data belong to uid and gid 1000 (system), which Roam's owner check refuses. Accept
    exactly that for a folder passed through on the way: not for the device policy's rules (root only), a file, a
    listing or a link, and not where others may write. Returns the text and how often it was changed."""
    def patched(match):
        role, element, rules = match.group(2), match.group(3), match.group(4)
        return (match.group(1) + f'if({MARK}process.platform==="android"&&{role}==="traversed"&&{rules}.owners.length>1'
                f'&&{element}.uid===1000&&{element}.gid===1000&&({element}.mode&2)===0)return;')
    return DISTRUST.subn(patched, source)


def patch_roam(package):
    main = pathlib.Path(package) / 'dist/main.js'
    text, count = trust_system_folders(main.read_text())
    if count != 1:
        raise SystemExit(f'Pi Roam changed: the owner check matched {count} times in {main}')
    main.write_text(text)


def replace_string(data, old, new):
    """Replaces a whole C string by a shorter one, padded, so nothing in the binary moves."""
    old, new = b'\0' + old + b'\0', b'\0' + new + b'\0'
    if len(new) > len(old):
        raise ValueError('the new string is longer')
    return data.replace(old, new.ljust(len(old), b'\0')), data.count(old)


def patch_binary(path, changes):
    data = path.read_bytes()
    for old, new in changes:
        data, count = replace_string(data, old, new)
        if count == 0:
            raise SystemExit(f'{path.name}: {old.decode()} not found')
    path.write_bytes(data)


def patch_termux(usr):
    usr = pathlib.Path(usr)
    # sshd takes an account's shell from here; bash reads its start files from Termux's prefix, which isn't ours to read
    for name in ['bin/sshd', 'libexec/sshd-session', 'libexec/sshd-auth']:
        patch_binary(usr / name, [(TERMUX + b'/bin/bash', b'/system/bin/sh')])
    patch_binary(usr / 'bin/bash', [(TERMUX + b'/etc/profile', b'/dev/null'), (TERMUX + b'/etc/bash.bashrc', b'/dev/null')])
    fix_shebangs(usr)


def fix_shebangs(usr):
    """termux-exec maps /usr/bin to our prefix, but never Termux's own path. Links count too: npm is one into lib/."""
    prefix = b'#!' + TERMUX + b'/bin/'
    for folder in ['bin', 'libexec/git-core']:
        for path in (usr / folder).iterdir() if (usr / folder).is_dir() else []:
            path = path.resolve()
            if not path.is_file() or not path.is_relative_to(usr.resolve()):
                continue
            data = path.read_bytes()
            if data.startswith(prefix):
                path.write_bytes(b'#!/usr/bin/' + data[len(prefix):])
