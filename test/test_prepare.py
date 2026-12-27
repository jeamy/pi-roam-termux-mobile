import importlib.util, pathlib, sys, tempfile, unittest

SCRIPTS = pathlib.Path(__file__).resolve().parent.parent / 'scripts'
sys.path.insert(0, str(SCRIPTS))
spec = importlib.util.spec_from_file_location('prepare', SCRIPTS / 'prepare-runtime.py')
prepare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare)


class Cache(unittest.TestCase):
    def test_a_damaged_payload_is_built_again(self):
        with tempfile.TemporaryDirectory() as folder:
            payload, stamp, last = (pathlib.Path(folder) / name for name in ['payload', 'stamp', 'last'])
            payload.write_bytes(b'whole')
            stamp.write_text(prepare.sha(payload) + '\n')
            last.write_text('inputs')
            self.assertTrue(prepare.fresh(payload, stamp, last, 'inputs'))
            self.assertFalse(prepare.fresh(payload, stamp, last, 'other inputs'))
            payload.write_bytes(b'damaged')
            self.assertFalse(prepare.fresh(payload, stamp, last, 'inputs'))


if __name__ == '__main__':
    unittest.main()
