import base64
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from types import SimpleNamespace

spec = importlib.util.spec_from_file_location('publisher', Path(__file__).parents[1] / 'publish-release.py')
publisher = importlib.util.module_from_spec(spec)
spec.loader.exec_module(publisher)


class PublicationGuardsTest(unittest.TestCase):
    def setUp(self):
        self.repo = 'owner/WebShortcuts'
        self.sha = 'a' * 40
        self.run = {
            'repository': {'full_name': self.repo},
            'head_repository': {'full_name': self.repo},
            'status': 'completed',
            'conclusion': 'success',
            'head_sha': self.sha,
            'path': '.github/workflows/android.yml',
            'event': 'workflow_dispatch',
        }

    def test_successful_exact_commit_build_is_accepted(self):
        publisher.validate_run(self.run, self.repo, self.sha)

    def test_main_source_requires_push_success_and_all_three_jobs(self):
        run = dict(self.run, event='push', head_branch='main')
        jobs = [dict(name=name, status='completed', conclusion='success') for name in
                ('Build APKs', 'Unit tests and lint', 'Android 35 device tests')]
        asset = dict(id=123, name='app-release.apk', expired=False, digest='sha256:123')
        with patch.dict(os.environ, GH_REPO=self.repo, BUILD_RUN_ID='123'), patch.object(publisher, 'api') as api:
            api.side_effect = [run, {'jobs': jobs}, {'artifacts': [asset]}]
            self.assertEqual(123, publisher.main_build()[2]['id'])
            for change in [dict(event='pull_request'), dict(event='workflow_dispatch'), dict(head_branch='dev'),
                           dict(conclusion='failure'), dict(head_repository={'full_name': 'fork/app'})]:
                api.side_effect = [dict(run, **change)]
                with self.subTest(change=change), self.assertRaises(ValueError):
                    publisher.main_build()
            api.side_effect = [run, {'jobs': jobs[:-1]}]
            with self.assertRaisesRegex(ValueError, 'Android 35'):
                publisher.main_build()
            api.side_effect = [run, {'jobs': jobs}, {'artifacts': [dict(asset, name='app-debug.apk')]}]
            with self.assertRaisesRegex(ValueError, 'app-release.apk'):
                publisher.main_build()

    def test_main_apk_is_verified_before_any_release_write(self):
        run = dict(self.run, run_number=179, html_url='https://example.org/run')
        artifact = {'digest': 'sha256:wrong'}
        with tempfile.TemporaryDirectory() as directory, patch.object(publisher, 'main_build',
                return_value=(self.repo, run, artifact)), patch.object(publisher, 'publish_assets') as publish, \
                patch.object(publisher, 'verify_apk_metadata', return_value=('1.5.5', 25)) as metadata, \
                patch.object(publisher, 'verify_apk_cert_sha256', return_value='0' * 64) as cert:
            saved = Path.cwd()
            try:
                os.chdir(directory)
                Path('downloaded-apks').mkdir()
                Path('downloaded-apks/app-release.apk').write_bytes(b'apk')
                with self.assertRaisesRegex(ValueError, 'digest'):
                    publisher.publish_main()
                artifact['digest'] = 'sha256:' + hashlib.sha256(b'apk').hexdigest()
                with self.assertRaisesRegex(ValueError, 'certificate'):
                    publisher.publish_main()
                publish.assert_not_called()
                cert.return_value = publisher.RELEASE_CERT_SHA256
                publisher.publish_main()
                self.assertEqual(self.sha, metadata.call_args.args[2])
                self.assertEqual('main-ci-179-aaaaaaa', publish.call_args.args[1])
                self.assertTrue(publish.call_args.kwargs['prerelease'])
                self.assertEqual(self.sha, publish.call_args.kwargs['target_sha'])
                self.assertEqual(b'apk', next(Path('release-assets').glob('*.apk')).read_bytes())
                self.assertIn(hashlib.sha256(b'apk').hexdigest(), Path('release-assets/SHA256SUMS.txt').read_text())
            finally:
                os.chdir(saved)

    def test_main_release_cannot_replace_an_existing_tag_or_stable_release(self):
        tag = 'main-ci-179-aaaaaaa'
        conflict = {'ref': 'refs/tags/' + tag, 'object': {'sha': 'b' * 40}}
        with patch.object(publisher, 'api', return_value=[conflict]) as api, \
                patch.object(publisher.subprocess, 'run') as view, patch.object(publisher, 'command') as write:
            with self.assertRaisesRegex(ValueError, 'another commit'):
                publisher.publish_assets(self.repo, tag, True, target_sha=self.sha)
            api.return_value = []
            view.return_value = SimpleNamespace(returncode=0, stdout=json.dumps({'isPrerelease': False}))
            with self.assertRaisesRegex(ValueError, 'unrelated release'):
                publisher.publish_assets(self.repo, tag, True, target_sha=self.sha)
            write.assert_not_called()

    def test_debug_and_release_have_distinct_package_ids(self):
        for debug, suffix in ((False, ''), (True, '.debug')):
            package = 'io.github.homura251.webshortcuts' + suffix
            metadata = f"package: name='{package}' versionCode='25' versionName='1.5.5'"
            with self.subTest(package=package), patch.object(publisher, 'command', return_value=metadata):
                args = (Path('app.apk'), 'v1.5.5', None, Path('/sdk/build-tools'))
                self.assertEqual(('1.5.5', 25), publisher.verify_apk_metadata(*args, debug=debug))
                with self.assertRaisesRegex(ValueError, 'package/version'):
                    publisher.verify_apk_metadata(*args, debug=not debug)

    def test_another_commit_cannot_be_released_under_this_tag(self):
        with self.assertRaisesRegex(ValueError, 'does not match'):
            publisher.validate_run(self.run, self.repo, 'b' * 40)

    def test_failed_or_incomplete_build_cannot_publish(self):
        for state, conclusion in [('in_progress', None), ('completed', 'failure'), ('completed', 'cancelled')]:
            run = dict(self.run, status=state, conclusion=conclusion)
            with self.assertRaisesRegex(ValueError, 'finish successfully'):
                publisher.validate_run(run, self.repo, self.sha)

    def test_artifacts_from_a_fork_cannot_publish(self):
        run = dict(self.run, head_repository={'full_name': 'fork/WebShortcuts'})
        with self.assertRaisesRegex(ValueError, 'this repository'):
            publisher.validate_run(run, self.repo, self.sha)

    def test_pull_request_merge_build_is_not_a_tag_build(self):
        run = dict(self.run, event='pull_request')
        with self.assertRaisesRegex(ValueError, 'merge build'):
            publisher.validate_run(run, self.repo, self.sha)

    def test_unrelated_workflow_cannot_publish(self):
        run = dict(self.run, path='.github/workflows/other.yml')
        with self.assertRaisesRegex(ValueError, 'Android CI'):
            publisher.validate_run(run, self.repo, self.sha)

    def test_apk_selection_accepts_raw_and_legacy_artifacts_without_ambiguity(self):
        names = ('app-release.apk', 'WebShortcuts-release')
        artifacts = [dict(id=index, name=name, expired=False) for index, name in enumerate(names, start=1)]
        for artifact in artifacts:
            with self.subTest(name=artifact['name']):
                self.assertEqual(artifact['id'], publisher.select_artifact([artifact], *names)['id'])
        with self.assertRaisesRegex(ValueError, 'ambiguous artifact'):
            publisher.select_artifact(artifacts, *names, required=False)

    def test_conflicting_manual_modes_fail_instead_of_reporting_false_success(self):
        with patch.dict('os.environ', {'INSPECT_RUN_ID': '42'}):
            with self.assertRaisesRegex(ValueError, 'not both'):
                publisher.inputs()

    def test_junit_suite_and_skip_counts_are_retained(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / 'TEST-jvm.xml').write_text('<testsuite tests="4" failures="0" errors="0" skipped="1"/>')
            (root / 'TEST-device.xml').write_text('<testsuites><testsuite tests="3" failures="0" errors="0"/></testsuites>')
            self.assertEqual({'tests': 7, 'failures': 0, 'errors': 0, 'skipped': 1}, publisher.test_counts(root))

    def test_empty_or_failing_junit_reports_block_publication(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(ValueError):
                publisher.test_counts(directory)
            (Path(directory) / 'TEST-failed.xml').write_text('<testsuite tests="3" failures="1" errors="0"/>')
            with self.assertRaises(ValueError):
                publisher.test_counts(directory)

    def test_keystore_base64_normalizes_crlf_pem_headers_urlsafe_and_unpadded_inputs(self):
        raw_bytes = b'\x30\x82\x01\x22' + bytes(range(64))
        standard = base64.b64encode(raw_bytes).decode()
        crlf_wrapped = '\ufeff"-----BEGIN CERTIFICATE-----\r\n' + standard[:24] + '\r\n  ' + standard[24:] + '\r\n-----END CERTIFICATE-----"\r\n'
        urlsafe_unpadded = base64.urlsafe_b64encode(raw_bytes).decode().rstrip('=')
        self.assertEqual(raw_bytes, publisher.decode_keystore(crlf_wrapped))
        self.assertEqual(raw_bytes, publisher.decode_keystore(urlsafe_unpadded))
        with self.assertRaisesRegex(ValueError, 'Invalid Base64'):
            publisher.decode_keystore('not!valid@base64$$$')

    def test_signing_passes_passwords_via_environment_not_argv(self):
        raw_bytes = b'\x30\x82\x01\x22' + bytes(range(64))
        encoded = base64.b64encode(raw_bytes).decode() + '\r\n'
        calls = []

        def fake_command(*args, env=None):
            calls.append((args, env))
            if 'verify' in args:
                return 'Signer #1 certificate SHA-256 digest: ' + ('c' * 64)
            Path(args[args.index('--out') + 1] if '--out' in args else args[-1]).write_bytes(b'apk')
            return ''

        with tempfile.TemporaryDirectory() as tmp:
            unsigned = Path(tmp) / 'unsigned.apk'
            signed = Path(tmp) / 'signed.apk'
            unsigned.write_bytes(b'unsigned-apk-bytes')
            env_vars = {
                'RELEASE_KEYSTORE_BASE64': encoded,
                'RELEASE_KEYSTORE_PASSWORD': 'super-secret-store-pass\r\n',
                'RELEASE_KEY_ALIAS': ' release-key \r\n',
                'RELEASE_KEY_PASSWORD': 'super-secret-key-pass\r\n',
            }
            with patch.dict('os.environ', env_vars, clear=False), patch.object(publisher, 'command', side_effect=fake_command):
                digest = publisher.sign_apk_file(unsigned, signed, Path('/sdk/build-tools/36.0.0'))

        self.assertEqual('c' * 64, digest)
        sign_call_args, sign_call_env = calls[1]
        joined_args = ' '.join(sign_call_args)
        self.assertNotIn('super-secret', joined_args)
        self.assertIn('env:_WS_KS_PASS', sign_call_args)
        self.assertEqual('release-key', sign_call_args[sign_call_args.index('--ks-key-alias') + 1])
        self.assertEqual('super-secret-store-pass', sign_call_env['_WS_KS_PASS'])
        self.assertEqual('super-secret-key-pass', sign_call_env['_WS_KEY_PASS'])

    def test_unsigned_fork_build_skips_signing_without_invoking_tools(self):
        with patch.dict('os.environ', {'RELEASE_KEYSTORE_BASE64': ''}), patch.object(publisher, 'command') as tool:
            self.assertIsNone(publisher.sign_apk_file(Path('missing.apk'), Path('unused.apk')))
        tool.assert_not_called()

    def test_incomplete_signing_configuration_fails_before_invoking_tools(self):
        env = {'RELEASE_KEYSTORE_BASE64': base64.b64encode(bytes(range(64))).decode(),
               'RELEASE_KEYSTORE_PASSWORD': '', 'RELEASE_KEY_ALIAS': 'release'}
        with patch.dict('os.environ', env), patch.object(publisher, 'command') as tool:
            with self.assertRaisesRegex(ValueError, 'must be configured'):
                publisher.sign_apk_file(Path('missing.apk'), Path('unused.apk'))
        tool.assert_not_called()

    def test_signed_stable_tag_is_published_as_official_release(self):
        self.assertFalse(publisher.is_prerelease_release('v1.5.0', True))
        self.assertTrue(publisher.is_prerelease_release('v1.5.0-rc1', True))
        self.assertTrue(publisher.is_prerelease_release('v1.5.0', False))


if __name__ == '__main__':
    unittest.main()
