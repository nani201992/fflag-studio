r"""Run from the repository root in two terminals (Firestore emulator 1.19.8):

java -jar ~/.cache/firebase/emulators/cloud-firestore-emulator-v1.19.8.jar \
    --host 127.0.0.1 --port 8788 --project_id demo-feedback --rules presets/firestore.rules
python3 presets/test_feedback_rules.py

The checks workflow also sets ANDROID_UPLOADS to the JSON Lines output of
FeedbackUploadTest.java to exercise requests serialized by the Android client.
"""
import base64
import http.client
import itertools
import json
import os
import secrets
import unittest

ROOT = '/v1/projects/demo-feedback/databases/(default)/documents/feedback_files'


def token_field(value):
    return base64.urlsafe_b64encode(json.dumps(value).encode()).decode().rstrip('=')


# Unsigned emulator user token. The emulator's admin token would bypass the rules.
TOKEN = token_field({'alg': 'none'}) + '.' + token_field({'sub': 'reporter'}) + '.'


def request(method, path, fields=None, auth=True, *, body=None):
    headers = {'Content-Type': 'application/json'}
    if auth:
        headers['Authorization'] = 'Bearer ' + TOKEN
    if fields is not None:
        body = json.dumps({'fields': {
            k: {'integerValue': str(v)} if isinstance(v, int) else {'stringValue': v}
            for k, v in fields.items()
        }})
    conn = http.client.HTTPConnection('127.0.0.1', 8788, timeout=15)
    try:
        conn.request(method, ROOT + path, body, headers)
        response = conn.getresponse()
        return response.status, response.read()[:500]
    finally:
        conn.close()


def legacy(size=1):
    return dict(of=secrets.token_hex(16), name='log.txt', mime='text/plain',
                size=size, data=base64.b64encode(bytes(size)).decode())


def chunks(size):
    fields = legacy(size)
    data = fields.pop('data')
    for part, start in enumerate(range(0, len(data), 900_000)):
        yield dict(fields, file=fields['of'] + '-2', part=part,
                   parts=(len(data) + 899_999) // 900_000, data=data[start:start + 900_000])


class FeedbackRules(unittest.TestCase):
    def create(self, doc, fields, expected=200, auth=True):
        status, detail = request('POST', '?documentId=' + doc, fields, auth)
        self.assertEqual(status, expected, detail)

    def test_legacy(self):
        # All padding lengths, including a whole file larger than one modern chunk.
        for slot, size in enumerate((1, 2, 786_000)):
            with self.subTest(slot=slot, size=size):
                fields = legacy(size)
                self.create(fields['of'] + '-' + str(slot), fields)

    def test_current(self):
        for size, count in [(1, 1), (675_000, 1), (675_001, 2), (3_000_000, 5)]:
            with self.subTest(size=size):
                parts = list(chunks(size))
                self.assertEqual(len(parts), count)
                for fields in parts:
                    self.create(fields['file'] + '-' + str(fields['part']), fields)

    @unittest.skipUnless(os.getenv('ANDROID_UPLOADS'), 'requires FeedbackUploadTest output')
    def test_android_uploads(self):
        # Submit the Android serializer's original REST bodies without re-encoding the fields.
        sizes = []
        with open(os.environ['ANDROID_UPLOADS'], 'rb') as uploads:
            for line in uploads:
                fields = json.loads(line)['fields']
                sizes.append(int(fields['size']['integerValue']))
                doc = fields['file']['stringValue'] + '-' + fields['part']['integerValue']
                status, body = request('POST', '?documentId=' + doc + '&mask.fieldPaths=of',
                                       body=line)
                self.assertEqual(status, 200, body)
                self.assertEqual(json.loads(body)['fields'], {'of': fields['of']})
        self.assertEqual(sizes, [1] + [3_000_000] * 5)

    def test_partial_chunk_metadata(self):
        keys = ['file', 'part', 'parts']
        for n in (1, 2):
            for subset in itertools.combinations(keys, n):
                with self.subTest(keys=subset):
                    fields = next(chunks(1))
                    for key in set(keys) - set(subset):
                        del fields[key]
                    # Use a valid legacy path so only the extra fields disqualify it.
                    self.create(fields['of'] + '-0', fields, 403)

    def test_common_fields(self):
        for current in (False, True):
            fields = next(chunks(1)) if current else legacy()
            doc = fields['file'] + '-0' if current else fields['of'] + '-0'
            for key in legacy():
                with self.subTest(current=current, missing=key):
                    incomplete = fields.copy()
                    del incomplete[key]
                    self.create(doc, incomplete, 403)
            for key, value in [('extra', 'x'), ('of', 'a' * 31), ('of', 1),
                               ('name', 'a' * 81), ('name', 1), ('mime', 'a' * 61),
                               ('mime', 1), ('size', '1'), ('size', 0), ('size', -1),
                               ('data', ''), ('data', 1)]:
                with self.subTest(current=current, key=key, value=value):
                    self.create(doc, dict(fields, **{key: value}), 403)

    def test_invalid_legacy(self):
        fields = legacy()
        doc = fields['of'] + '-0'
        for suffix in ('-3', '-0-0'):
            self.create(fields['of'] + suffix, fields, 403)
        self.create(secrets.token_hex(16) + '-0', fields, 403)
        for change in [dict(size=900_001), dict(size=4), dict(data='!!!!'), dict(data='AAAA')]:
            with self.subTest(change=change):
                self.create(doc, dict(fields, **change), 403)

    def test_invalid_chunks(self):
        fields = next(chunks(1))
        for key, value in [('file', 'x' * 32), ('file', 'x' * 41), ('file', 1),
                           ('part', '0'), ('part', -1), ('part', 1),
                           ('parts', '1'), ('parts', 0), ('parts', 9),
                           ('size', 3_000_001), ('data', 'A' * 900_001)]:
            with self.subTest(key=key, value=str(value)[:45]):
                self.create(fields['file'] + '-0', dict(fields, **{key: value}), 403)

    def test_authenticated_create_only(self):
        for fields in (legacy(), next(chunks(1))):
            doc = fields.get('file', fields['of']) + '-0'
            self.create(doc, fields, 403, auth=False)
            self.create(doc, fields)
            for method in ('GET', 'PATCH', 'DELETE'):
                with self.subTest(doc=doc, method=method):
                    body = dict(fields, name='changed') if method == 'PATCH' else None
                    status, detail = request(method, '/' + doc, body)
                    self.assertEqual(status, 403, detail)
        self.assertEqual(request('GET', '')[0], 403)


if __name__ == '__main__':
    unittest.main()
