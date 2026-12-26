import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import publish_sites as sites


class SitePublisherTests(unittest.TestCase):
    def test_everia_archive_stays_on_its_native_dated_template(self):
        rule = dict(engine="wordpress-photo-v1", host="everia.club", name="Everia",
                    archive="main#results", item="article.post", link="h3 a", thumb="img.cover",
                    container="div.gallery", image="figure img", contentPager="div.pages a", pager="a.next")
        row = dict(id="everia", status="active", version=1, engine="rust-rules", minHostVersion=60)
        body = json.dumps(rule).encode()
        asset = self.root / "everia.json"
        asset.write_bytes(body)
        self.source.write_text(json.dumps(dict(schemaVersion=1, revision=1, entries=[row])))
        sites.prepare(self.source, self.index)
        manifest = sites.parse_index(self.index.read_bytes())
        self.assertEqual(hashlib.sha256(body).hexdigest(), manifest["entries"][0]["sha256"])
        self.assertNotIn("workerSha256", manifest)
        for key in ("engine", "minHostVersion"):
            with self.assertRaises(ValueError):
                sites.rule(self.root, "everia", {k: v for k, v in row.items() if k != key})
        for patch in [dict(host="cdn.everia.club"), dict(engine="json-photo-v1"), dict(search="s"),
                      dict(archive="a."), dict(archive="main div b a span b"), dict(contentPager="a[href]"),
                      dict(image="img" * 33), dict(mediaHost="extra.example")]:
            asset.write_text(json.dumps({**rule, **patch}))
            with self.assertRaises(ValueError, msg=str(patch)):
                sites.prepare(self.source, self.index)
        asset.write_bytes(body + b" " * (4097 - len(body)))
        with self.assertRaises(ValueError):
            sites.prepare(self.source, self.index)
        self.rule.write_text(json.dumps(dict(rule, host="photos.example")))
        with self.assertRaises(ValueError):
            sites.rule(self.root, "newphoto", dict(row, id="newphoto"))
        self.rule.write_text(json.dumps(dict(engine="wordpress-photo-v1", host="everia.club", name="Alias")))
        with self.assertRaises(ValueError):
            sites.rule(self.root, "newphoto", dict(row, id="newphoto"))

    def test_json_rules_are_data_only_and_require_an_explicit_host_floor(self):
        rule = dict(engine="json-photo-v1", host="photos.example", name="Photos",
                    item="data.posts", title="label", link="url", container="album.images")
        self.rule.write_text(json.dumps(rule))
        draft = json.loads(self.source.read_bytes())
        row = draft["entries"][1]
        row["engine"] = "rust-rules"
        self.source.write_text(json.dumps(draft))
        with self.assertRaises(ValueError):
            sites.prepare(self.source, self.index)
        row["minHostVersion"] = 60
        self.source.write_text(json.dumps(draft))
        sites.prepare(self.source, self.index)
        index = sites.parse_index(self.index.read_bytes())
        self.assertNotIn("workerSha256", index)
        self.assertEqual("rust-rules", index["entries"][1]["engine"])
        for field in ["data.*", "a.b.c.d.e.f", "a[0]", "a..b", "#body"]:
            self.rule.write_text(json.dumps(dict(rule, item=field)))
            with self.assertRaises(ValueError):
                sites.prepare(self.source, self.index)

    def test_baseline_is_content_addressed_and_cannot_replace_an_index(self):
        dex = b"dex\n037\x00fixture"
        (self.root / "classes.dex").write_bytes(dex)
        pin = hashlib.sha256(dex).hexdigest()
        with self.assertRaises(ValueError):
            sites.publish_base(self.root, "0" * 64, self.root)
        self.assertFalse((self.root / "raven").exists())
        self.assertEqual(pin, sites.publish_base(self.root, pin, self.root))
        self.assertEqual(dex, (self.root / f"raven/sites/packages/{pin}.dex").read_bytes())
        self.assertFalse((self.root / "raven/sites/index.json").exists())

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.source = self.root / "source.json"
        self.rule = self.root / "newphoto.json"
        self.rule.write_bytes(b'{"engine":"wordpress-photo-v1","host":"photos.example","name":"Example"}')
        self.index = self.root / "index.json"
        self.source.write_bytes(b'{"schemaVersion":1,"revision":1,"entries":['
                                b'{"id":"iwara","status":"disabled"},'
                                b'{"id":"newphoto","status":"active","version":1}]}')

    def test_paired_build_checks_both_histories_and_does_not_reship_retired_dex(self):
        row = dict(id="cosblay", status="active", version=1,
                   entry="com.raven.app.sites.gallery.CosblaySitePlugin")
        self.source.write_text(json.dumps(dict(schemaVersion=2, revision=1, entries=[row])))
        (self.root / "worker.dex").write_bytes(b"dex\n039\0worker")
        (self.root / "cosblay.dex").write_bytes(b"dex\n039\0site")
        prior = dict(row, version=5, sha256="a"*64)
        retired = dict(prior, id="archived", entry="com.raven.app.sites.gallery.ArchivedSitePlugin")
        legacy = dict(schemaVersion=2, revision=9, entries=[prior, retired], workerSha256="b"*64)
        signed = dict(legacy, schemaVersion=3, revision=8, entries=[dict(prior, version=4)])
        v3 = self.root / "previous.json"
        self.index.write_text(json.dumps(legacy))
        v3.write_text(json.dumps(signed))
        with self.assertRaises(ValueError):
            sites.prepare_pair(self.source, self.index, v3, [], 61)
        with self.assertRaises(ValueError):
            sites.prepare_pair(self.source, self.index, v3, ["archived"], 0)
        sites.prepare_pair(self.source, self.index, v3, ["archived"], 61)
        pair = [sites.parse_index((self.root / f"index-v{v}.json").read_bytes()) for v in (2, 3)]
        self.assertEqual([10, 11], [p["revision"] for p in pair])
        sites.check_upgrade(pair[0], pair[1])
        for catalog in pair:
            self.assertEqual(61, catalog["entries"][0]["minHostVersion"])
            self.assertEqual(6, catalog["entries"][0]["version"])
            self.assertEqual("retired", catalog["entries"][1]["status"])
            self.assertEqual(2, len(list(sites.assets(self.root, catalog, publishing=True))))

        row["minHostVersion"] = 61
        self.source.write_text(json.dumps(dict(schemaVersion=2, revision=1, entries=[row])))
        sites.prepare_pair(self.source, self.index, v3, ["archived"])
        self.assertEqual(pair[1], sites.parse_index((self.root / "index-v3.json").read_bytes()))
        signed["entries"][0]["minHostVersion"] = 62
        v3.write_text(json.dumps(signed))
        sites.prepare_pair(self.source, self.index, v3, ["archived"], 60)
        for version in (2, 3):
            catalog = sites.parse_index((self.root / f"index-v{version}.json").read_bytes())
            self.assertEqual(62, catalog["entries"][0]["minHostVersion"])

    def test_pair_preserves_unchanged_packages_across_channels(self):
        descriptor = dict(id="iwara", displayName="Example", defaultHost="video.example",
                          primaryKind="VIDEO", capabilities=["FEED"])
        rows = [
            dict(id="iwara", status="active", version=1, minHostVersion=61, descriptor=descriptor,
                 entry="com.raven.app.sites.video.IwaraSitePlugin"),
            dict(id="cosblay", status="active", version=1, minHostVersion=61,
                 entry="com.raven.app.sites.gallery.CosblaySitePlugin"),
        ]
        for name in ("worker", "iwara", "cosblay"):
            (self.root / f"{name}.dex").write_bytes(b"dex\n039\0" + name.encode())
        draft = dict(schemaVersion=3, revision=1, entries=rows)
        self.source.write_text(json.dumps(draft))
        v3 = self.root / "previous.json"
        sites.prepare(self.source, v3)
        signed = json.loads(v3.read_bytes())
        signed["revision"] = 11
        signed["entries"][0]["version"] = 7
        signed["entries"][1]["version"] = 6
        v3.write_text(json.dumps(signed))
        legacy = json.loads(v3.read_bytes())
        legacy.update(schemaVersion=2, revision=10)
        legacy["entries"][0].pop("descriptor")
        legacy["entries"][0]["version"] = 6
        self.index.write_text(json.dumps(legacy))

        def build():
            self.source.write_text(json.dumps(draft))
            sites.prepare_pair(self.source, self.index, v3, [])
            return [sites.parse_index((self.root / f"index-v{v}.json").read_bytes()) for v in (2, 3)]

        self.assertEqual([dict(legacy, revision=12), dict(signed, revision=13)], build())
        descriptor["defaultHost"] = "new.example"
        v2_next, v3_next = build()
        self.assertEqual(legacy["entries"], v2_next["entries"])
        self.assertEqual(8, v3_next["entries"][0]["version"])
        descriptor["defaultHost"] = "video.example"

        for field, value, expected in [("minHostVersion", 62, 7), ("version", 12, 12)]:
            with self.subTest(field=field):
                original = rows[1][field]
                rows[1][field] = value
                for catalog in build():
                    self.assertEqual(expected, catalog["entries"][1]["version"])
                rows[1][field] = original

        (self.root / "cosblay.dex").write_bytes(b"dex\n039\0changed")
        for previous, current in zip((legacy, signed), build()):
            self.assertEqual(previous["entries"][0], current["entries"][0])
            self.assertEqual(7, current["entries"][1]["version"])

        (self.root / "worker.dex").write_bytes(b"dex\n039\0new-worker")
        v2_next, v3_next = build()
        self.assertEqual([8, 7], [row["version"] for row in v2_next["entries"]])
        self.assertEqual([9, 7], [row["version"] for row in v3_next["entries"]])

    def test_native_packages_are_bound_to_worker_and_entry(self):
        draft = {"schemaVersion": 2, "revision": 1, "entries": [
            {"id": "cosblay", "status": "active", "version": 1,
             "entry": "com.raven.app.sites.gallery.CosblaySitePlugin"}]}
        self.source.write_text(json.dumps(draft))
        worker = b"dex\n039\0worker"
        code = b"dex\n039\0site"
        (self.root / "worker.dex").write_bytes(worker)
        (self.root / "cosblay.dex").write_bytes(code)
        sites.prepare(self.source, self.index)
        data = sites.parse_index(self.index.read_bytes())
        self.assertEqual(hashlib.sha256(worker).hexdigest(), data["workerSha256"])
        self.assertEqual(hashlib.sha256(code).hexdigest(), data["entries"][0]["sha256"])
        for bad in ["org.other.Plugin", "com.raven.app.sites...FakeSitePlugin", "../anything"]:
            draft["entries"][0]["entry"] = bad
            self.source.write_text(json.dumps(draft))
            with self.assertRaises(ValueError):
                sites.prepare(self.source, self.index)

    def test_standalone_identity_is_bound_to_public_origin(self):
        info = {"id": "sample", "displayName": "Sample", "defaultHost": "sample.example",
                "primaryKind": "VIDEO", "capabilities": ["FEED", "SEARCH"]}
        row = {"id": "sample", "status": "active", "version": 1,
               "entry": "com.raven.app.sites.portable.SampleSitePlugin", "descriptor": info}
        data = {"schemaVersion": 2, "revision": 1, "entries": [row]}
        sites.parse_index(json.dumps(data).encode(), draft=True)
        for patch in ({"id": "another"}, {"defaultHost": "127.0.0.1"}, {"capabilities": ["FEED", "AUTH"]},
                      {"networkProfile": {"apiHosts": ["other.example"]}}):
            row["descriptor"] = {**info, **patch}
            with self.assertRaises(ValueError):
                sites.parse_index(json.dumps(data).encode(), draft=True)
        newer = {**data, "revision": 2, "entries": [
            {**row, "version": 2, "descriptor": {**info, "defaultHost": "another.example"}}]}
        row["descriptor"] = info
        with self.assertRaises(ValueError):
            sites.check_upgrade(data, newer)

    def test_v3_origin_migration_requires_a_new_version_and_valid_hosts(self):
        info = {"id": "iwara", "displayName": "Fixture", "defaultHost": "old.example",
                "primaryKind": "VIDEO", "capabilities": ["FEED"], "mirrorHosts": ["mirror.example"],
                "networkProfile": {"apiHosts": ["data.example"], "mediaDomains": ["cdn.example"]}}
        row = {"id": "iwara", "status": "active", "version": 1,
               "entry": "com.raven.app.sites.portable.FixtureSitePlugin", "descriptor": info}
        previous = {"schemaVersion": 3, "revision": 1, "entries": [row]}
        sites.parse_index(json.dumps(previous).encode(), draft=True)
        changed = {**row, "descriptor": {**info, "defaultHost": "new.example"}}
        candidate = {**previous, "revision": 2, "entries": [changed]}
        with self.assertRaises(ValueError):
            sites.check_upgrade(previous, candidate)
        changed["version"] = 2
        sites.check_upgrade(previous, candidate)
        for origin in ("127.0.0.1", "*.example", "private.local"):
            changed["descriptor"]["defaultHost"] = origin
            with self.assertRaises(ValueError):
                sites.parse_index(json.dumps(candidate).encode(), draft=True)

    def test_prepare_and_validate(self):
        sites.prepare(self.source, self.index)
        data = json.loads(self.index.read_bytes())
        self.assertEqual(hashlib.sha256(self.rule.read_bytes()).hexdigest(), data["entries"][1]["sha256"])
        for change in ({"revision": 0}, {"entries": data["entries"] * 2},
                       {"entries": [{"id": "../a", "status": "active"}]},
                       {"entries": [{"id": "photo", "status": "del"}]}):
            with self.assertRaises(ValueError):
                sites.parse_index(json.dumps({**data, **change}).encode())

    @unittest.skipUnless(shutil.which("openssl"), "OpenSSL required")
    def test_dual_publication_verifies_both_signers_and_payloads(self):
        draft = {"schemaVersion": 2, "revision": 1, "entries": [
            {"id": "cosblay", "status": "active", "version": 1,
             "entry": "com.raven.app.sites.gallery.CosblaySitePlugin"}]}
        self.source.write_text(json.dumps(draft))
        for name in ("worker", "cosblay"):
            (self.root / f"{name}.dex").write_bytes(b"dex\n039\0" + name.encode())
        sites.prepare(self.source, self.index)

        def signed(name):
            fixture = self.root / f"{name}.pem"
            public = self.root / f"{name}.der"
            sig = self.root / f"{name}.sig"
            for args in (
                    ["genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048", "-out", fixture],
                    ["pkey", "-in", fixture, "-pubout", "-outform", "DER", "-out", public],
                    ["dgst", "-sha256", "-sign", fixture, "-out", sig, self.index]):
                subprocess.run(["openssl", *args], capture_output=True, check=True)
            return sig, public

        web = self.root / "web"
        config = signed("config")
        code = signed("code")
        args = self.index, *config, web
        with self.assertRaises(ValueError):
            sites.publish(*args)
        with self.assertRaises(ValueError):
            sites.publish(*args, *config)
        with self.assertRaises(subprocess.CalledProcessError):
            sites.publish(*args, config[0], code[1])
        digest = sites.publish(*args, *code)
        root = web / "raven/sites"
        self.assertEqual(code[0].read_bytes(), (root / f"signatures/{digest}.code.sig").read_bytes())
        self.assertEqual(2, len(list((root / "packages").glob("*.dex"))))
        (self.root / "worker.dex").write_bytes(b"dex\n039\0bad")
        with self.assertRaises(ValueError):
            sites.publish(*args, *code)
        legacy = self.index.read_bytes()
        self.assertEqual(legacy, (root / "index.json").read_bytes())

        draft["schemaVersion"] = 3
        draft["revision"] = 2
        draft["entries"][0]["descriptor"] = {
            "id": "cosblay", "displayName": "Fixture", "defaultHost": "new.example",
            "primaryKind": "PHOTO", "capabilities": ["FEED"],
        }
        self.source.write_text(json.dumps(draft))
        sites.prepare(self.source, self.index)
        config_v3, code_v3 = signed("config-v3"), signed("code-v3")
        new_digest = sites.publish(self.index, *config_v3, web, *code_v3)
        v3 = root / "v3"
        self.assertEqual(self.index.read_bytes(), (v3 / "index.json").read_bytes())
        self.assertEqual(code_v3[0].read_bytes(), (v3 / f"signatures/{new_digest}.code.sig").read_bytes())
        self.assertEqual(legacy, (root / "index.json").read_bytes())

    @unittest.skipUnless(shutil.which("openssl"), "OpenSSL required")
    def test_atomic_publication(self):
        public = self.root / "test.der"
        fixture = self.root / "fixture.pem"
        sig = self.root / "index.json.sig"
        web = self.root / "web"
        installed = web / "raven/sites/index.json"

        def openssl(*args):
            subprocess.run(["openssl", *args], capture_output=True, check=True)

        openssl("genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048", "-out", fixture)
        openssl("pkey", "-in", fixture, "-pubout", "-outform", "DER", "-out", public)

        def sign():
            openssl("dgst", "-sha256", "-sign", fixture, "-out", sig, self.index)

        def publish():
            return sites.publish(self.index, sig, public, web)

        sites.prepare(self.source, self.index)
        sign()
        digest = publish()
        original = installed.read_bytes()
        self.assertEqual(original, self.index.read_bytes())
        self.assertEqual(sig.read_bytes(), (installed.parent / f"signatures/{digest}.sig").read_bytes())
        self.assertEqual(digest, publish())
        self.index.write_bytes(original.replace(b'"revision": 1', b'"revision": 2'))
        with self.assertRaises(subprocess.CalledProcessError):
            publish()
        sign()
        self.rule.write_bytes(b'{}')
        with self.assertRaises(ValueError):
            publish()
        self.assertEqual(original, installed.read_bytes())
        self.index.write_bytes(b'{"schemaVersion":1,"revision":3,"entries":[]}')
        sign()
        with self.assertRaises(ValueError):
            publish()
        self.assertEqual(original, installed.read_bytes())


if __name__ == "__main__":
    unittest.main()
