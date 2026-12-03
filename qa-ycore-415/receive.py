import base64
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import time

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

tmp = Path(os.environ['RUNNER_TEMP'])
repo = os.environ['GITHUB_REPOSITORY']
run_id = os.environ['GITHUB_RUN_ID']
branch = os.environ['GITHUB_REF_NAME']
expected = 'dabcafb89e3e16ce46bd24fba33fcc97ea0b440a7b30372f71ce952f1701dd61'
endpoint = f'repos/{repo}/contents/qa-delivery/run-{run_id}.json?ref={branch}'
for attempt in range(180):
    result = subprocess.run(['gh', 'api', endpoint], capture_output=True)
    if result.returncode == 0:
        manifest = json.loads(base64.b64decode(json.loads(result.stdout)['content']))
        break
    time.sleep(10)
else:
    raise TimeoutError('Package delivery did not arrive')
if manifest['run'] != run_id or manifest['sha256'] != expected:
    raise ValueError('Unexpected package manifest')
private = serialization.load_pem_private_key((tmp / 'receiver.pem').read_bytes(), password=None)
key = private.decrypt(base64.b64decode(manifest['wrapped']), padding.OAEP(
    mgf=padding.MGF1(hashes.SHA256()), algorithm=hashes.SHA256(), label=None))
ciphertext = bytearray()
for sha in manifest['parts']:
    if not re.fullmatch('[0-9a-f]{40}', sha):
        raise ValueError('Invalid blob')
    item = json.loads(subprocess.check_output(['gh', 'api', f'repos/{repo}/git/blobs/{sha}']))
    ciphertext.extend(base64.b64decode(item['content']))
data = AESGCM(key).decrypt(base64.b64decode(manifest['nonce']), bytes(ciphertext), expected.encode())
if hashlib.sha256(data).hexdigest() != expected:
    raise ValueError('Package digest mismatch')
(tmp / 'player.apk').write_bytes(data)
