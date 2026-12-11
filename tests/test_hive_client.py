"""Hive client: Cognito SRP claim against a simulated server, day bounds, history parsing. No network."""
import base64
import hashlib
import hmac
import secrets
from datetime import date, datetime, timezone

from analysis import hive_client as h


def _server_key(salt, password, user, A, pool='SamNfoWtf'):
    """What Cognito derives for the same exchange: returns (B, key-builder)."""
    up = h._hash_hex(f'{pool}{user}:{password}'.encode())
    x = int(h._hash_hex(bytes.fromhex(h._pad_hex(salt) + up)), 16)
    v = pow(h.G, x, h.N)
    b = secrets.randbelow(h.N)
    B = (h.K * v + pow(h.G, b, h.N)) % h.N
    u = int(h._hash_hex(bytes.fromhex(h._pad_hex(A) + h._pad_hex(B))), 16)
    S = pow(A * pow(v, u, h.N), b, h.N)
    prk = hmac.new(bytes.fromhex(h._pad_hex(format(u, 'x'))), bytes.fromhex(h._pad_hex(S)),
                   hashlib.sha256).digest()
    return B, hmac.new(prk, b'Caldera Derived Key\x01', hashlib.sha256).digest()[:16]


def test_srp_claim_matches_server():
    srp = h.SrpSession()
    salt, user, pw = secrets.token_hex(16), 'user-id', 'a password'
    B, key = _server_key(salt, pw, user, srp.A)
    block = base64.b64encode(b'block').decode()
    now = datetime(2026, 12, 4, 9, 5, 3, tzinfo=timezone.utc)
    resp = srp.claim({'USER_ID_FOR_SRP': user, 'SRP_B': format(B, 'x'), 'SALT': salt,
                      'SECRET_BLOCK': block}, pw, now)
    assert resp['TIMESTAMP'] == 'Fri Dec 4 09:05:03 UTC 2026'      # day not zero-padded
    msg = b'SamNfoWtf' + user.encode() + b'block' + resp['TIMESTAMP'].encode()
    assert resp['PASSWORD_CLAIM_SIGNATURE'] == base64.b64encode(
        hmac.new(key, msg, hashlib.sha256).digest()).decode()


def test_pad_hex():
    assert h._pad_hex(0xabc) == '0abc'
    assert h._pad_hex(0x8f) == '008f'
    assert h._pad_hex(0x7f) == '7f'


def test_day_bounds_local_time():
    s, e = h.day_bounds_ms(date(2026, 7, 1))                         # BST: starts 23:00 UTC
    assert datetime.fromtimestamp(s / 1000, timezone.utc) == datetime(2026, 6, 30, 23, tzinfo=timezone.utc)
    assert e - s == 24 * 3600 * 1000 - 1
    s, e = h.day_bounds_ms(date(2026, 10, 25))                       # clocks go back: 25 h
    assert e - s == 25 * 3600 * 1000 - 1


def test_series_and_final():
    data = {'temperature': {'1764835200000': 18.5, '1764834900': 18.0}}
    pts = h.series(data, 'temperature')
    assert [v for _, v in pts] == [18.0, 18.5]
    assert pts[0][0].tzinfo is not None
    assert h.day_is_final(date(2026, 12, 1), date(2026, 12, 4))
    assert not h.day_is_final(date(2026, 12, 3), date(2026, 12, 4))


def test_jwt_expiry():
    payload = base64.urlsafe_b64encode(b'{"exp": 1764838800}').decode().rstrip('=')
    assert h.jwt_expiry(f'x.{payload}.y') == 1764838800
    assert h.jwt_expiry('garbage') == 0.0


def test_device_verifier_matches_srp_formula():
    """ConfirmDevice verifier = g^H(salt | H(groupKey deviceKey:password)) mod N, padded."""
    import base64
    import hashlib
    from analysis.hive_client import G, N, _pad_hex, device_verifier
    config, password = device_verifier('-grp', 'eu-west-1_dev', 'pw', '8a' * 16)
    assert password == 'pw'
    salt = base64.standard_b64decode(config['Salt'])
    assert salt == bytes.fromhex('00' + '8a' * 16)
    inner = hashlib.sha256(b'-grpeu-west-1_dev:pw').hexdigest()
    x = int(hashlib.sha256(salt + bytes.fromhex(inner)).hexdigest(), 16)
    assert base64.standard_b64decode(config['PasswordVerifier']) == bytes.fromhex(
        _pad_hex(pow(G, x, N)))
    _, random_pw = device_verifier('-grp', 'eu-west-1_dev')
    assert len(base64.standard_b64decode(random_pw)) == 40
