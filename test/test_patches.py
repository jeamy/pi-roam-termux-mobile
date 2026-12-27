import json, pathlib, subprocess, sys, tempfile, unittest
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent / 'scripts'))
import patches

DISTRUST = '''function distrust(role,element,rules,next){if(rules.kind==="unchecked")return;let{uid:uid2,gid,mode}=element;
if(!rules.owners.includes(uid2))return"owner";if((mode&2)!==0)return"others"}'''


class OwnerCheck(unittest.TestCase):
    def test_only_the_system_folders_on_the_way_are_trusted(self):
        text, count = patches.trust_system_folders(DISTRUST)
        self.assertEqual(count, 1)
        cases = [
            ('android', 'traversed', 1000, 1000, 0o771, [10054, 0], None),
            ('android', 'traversed', 1000, 1000, 0o773, [10054, 0], 'owner'),
            ('android', 'traversed', 2000, 1000, 0o771, [10054, 0], 'owner'),
            ('android', 'traversed', 1000, 1000, 0o771, [0], 'owner'),
            ('android', 'file', 1000, 1000, 0o600, [10054, 0], 'owner'),
            ('android', 'listing', 1000, 1000, 0o700, [10054, 0], 'owner'),
            ('linux', 'traversed', 1000, 1000, 0o771, [10054, 0], 'owner'),
        ]
        script = text + ''';const out=[];for(const [p,role,uid,gid,mode,owners] of JSON.parse(process.argv[1])){
Object.defineProperty(process,"platform",{value:p});out.push(distrust(role,{uid,gid,mode},{kind:"checked",owners})??null)}
console.log(JSON.stringify(out))'''
        out = subprocess.check_output(['node', '-e', script, json.dumps([case[:6] for case in cases])], text=True)
        self.assertEqual(json.loads(out), [case[6] for case in cases])

    def test_changed_code_is_not_patched(self):
        self.assertEqual(patches.trust_system_folders('function distrust(a){return}')[1], 0)


class Strings(unittest.TestCase):
    def test_a_whole_string_is_replaced_in_place(self):
        data, count = patches.replace_string(b'x\0/long/path\0/long/path/more\0', b'/long/path', b'/s')
        self.assertEqual((data, count), (b'x\0/s' + b'\0' * 9 + b'/long/path/more\0', 1))

    def test_shebangs_are_fixed_behind_links_too(self):
        with tempfile.TemporaryDirectory() as folder:
            usr = pathlib.Path(folder)
            (usr / 'bin').mkdir()
            (usr / 'lib').mkdir()
            (usr / 'lib/npm-cli.js').write_bytes(b'#!' + patches.TERMUX + b'/bin/env node\nx')
            (usr / 'bin/npm').symlink_to('../lib/npm-cli.js')
            patches.fix_shebangs(usr)
            self.assertEqual((usr / 'bin/npm').read_bytes(), b'#!/usr/bin/env node\nx')


if __name__ == '__main__':
    unittest.main()
