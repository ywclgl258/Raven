import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import publish_mirrors as mirrors


class MirrorManifestTests(unittest.TestCase):
    def test_closed_schema(self):
        for patch in (b'{"js":"run"}', b'{"apiHosts":["https://api.example"]}',
                      b'{"hosts":["http://example.org"]}', b'{"hosts":["https://a.b/path"]}',
                      b'{"hosts":["https://x.local"]}', b'{"hosts":["https://1.2.3.4"]}',
                      b'{"hosts":[],"hosts":[]}'):
            with self.subTest(patch=patch), self.assertRaises(ValueError):
                mirrors.revision(b'{"schemaVersion":1,"publishedAt":1,"entries":{"missav":' + patch + b'}}')

    @unittest.skipUnless(os.name == 'posix' and shutil.which('openssl'), 'Linux mirror publisher uses flock and OpenSSL')
    def test_only_verified_increasing_revisions_are_installed(self):
        with tempfile.TemporaryDirectory() as scratch:
            root = Path(scratch)
            private = root / 'fixture-only.pem'
            public = root / 'fixture.der'
            manifest = root / 'mirrors.json'
            signature = root / 'mirrors.json.sig'
            web = root / 'public'
            current = web / 'raven/mirror-channel/current'

            def openssl(*args):
                subprocess.run(['openssl', *args], check=True, capture_output=True)

            def install():
                return mirrors.publish(manifest, signature, public, web)

            def sign():
                openssl('dgst', '-sha256', '-sign', private, '-out', signature, manifest)

            openssl('genpkey', '-algorithm', 'RSA', '-pkeyopt', 'rsa_keygen_bits:2048', '-out', private)
            openssl('pkey', '-in', private, '-pubout', '-outform', 'DER', '-out', public)
            body = b'{"schemaVersion":1,"publishedAt":2,"entries":{}}'
            manifest.write_bytes(body)
            sign()
            first = install()
            self.assertEqual(first, install())
            manifest.write_bytes(body.replace(b':2', b':3'))
            with self.assertRaises(subprocess.CalledProcessError):
                install()
            self.assertEqual(body, (current / 'mirrors.json').read_bytes())
            manifest.write_bytes(body.replace(b':2', b':1'))
            sign()
            with self.assertRaises(ValueError):
                install()
            self.assertEqual(first, current.readlink().name)
            manifest.write_bytes(body.replace(b':2', b':3'))
            sign()
            self.assertNotEqual(first, install())
            self.assertEqual(manifest.read_bytes(), (current / 'mirrors.json').read_bytes())
            self.assertEqual(signature.read_bytes(), (current / 'mirrors.json.sig').read_bytes())
