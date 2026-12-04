"""Run with python -m unittest discover -s android/tests -p test_*.py."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

BUILD = Path(__file__).resolve().parents[1] / 'build.py'


class SigningIdentityTests(unittest.TestCase):
    # Deleting the fail-closed guard would generate a new publisher identity on a fresh host.
    def run_without_identity(self, present=()):
        with tempfile.TemporaryDirectory() as tmp:
            home = Path(tmp)
            signing = home / '.local/share/antitb-signing'
            if present:
                signing.mkdir(parents=True)
                for name in present:
                    (signing / name).write_bytes(b'existing-test-fixture')
            before = {p.name: p.read_bytes() for p in signing.glob('*')}
            env = {**os.environ, 'HOME': tmp, 'USERPROFILE': tmp}
            result = subprocess.run([sys.executable, str(BUILD), '--sdk', str(home / 'sdk'), '--output', str(home / 'release.apk')], env=env, capture_output=True, text=True)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('Existing release signing key required', result.stderr)
            self.assertEqual({p.name: p.read_bytes() for p in signing.glob('*')}, before)
            self.assertFalse((home / 'release.apk').exists())

    def test_fresh_host_fails_without_creating_signing_identity(self):
        self.run_without_identity()

    def test_missing_password_does_not_replace_the_existing_key(self):
        self.run_without_identity(('release.jks',))

    def test_missing_key_does_not_replace_the_existing_password(self):
        self.run_without_identity(('password',))

if __name__ == '__main__':
    unittest.main()
