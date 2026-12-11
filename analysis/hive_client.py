"""Client for Hive (British Gas) heating history: indoor temperature, target and boiler relay.

There is no public API; this follows the Hive Android app (React Native/Hermes, v15.09):
- Sign-in is AWS Cognito (user pool eu-west-1_SamNfoWtf, public app client), USER_SRP_AUTH with
  an SMS code if two-factor is on. The ID/access tokens last an hour; the refresh token renews them
  (REFRESH_TOKEN_AUTH), so the password is only needed on first run or once that is rejected.
  The pool tracks devices, so sign-in confirms a device (ConfirmDevice) and every refresh sends
  its DEVICE_KEY; without it Cognito answers "Invalid Refresh Token".
- Products (to find the heating device) come from beekeeper-uk.hivehome.com/1.0/products, with the
  raw ID token as Authorization.
- History is the app's measurements service:
  GET https://measurements.tsdb.prod.bgchprod.info/devices?devices={id}&from={ms}&to={ms}
      &operation=avg
  (the Heating history day screen), with Bearer auth, id = the boiler module (product parent). The
  response is {"devices": {id: {"temperature": {unix s: °C}, "heat_target", "heating_relay" (0/1),
  "operating_state_reason", "lqi", "rssi"}}}; temperature every ~5 min, the rest ~20 min.
  A day with nothing gives HTTP 404 {"message": "no data found"}, returned here as no devices.
The session is kept in {data_dir}/.session.json (mode 0600). Nothing identifying is printed.
"""
import base64
import getpass
import hashlib
import hmac
import json
import os
import re
import secrets
import time
from datetime import date, datetime, timedelta, timezone
from zoneinfo import ZoneInfo

import aiohttp

REGION = 'eu-west-1'
USER_POOL_ID = 'eu-west-1_SamNfoWtf'
CLIENT_ID = '3rl4i0ajrmtdm8sbre54p9dvd9'
COGNITO_URL = f'https://cognito-idp.{REGION}.amazonaws.com/'
BEEKEEPER_URL = 'https://beekeeper-uk.hivehome.com/1.0'
MEASUREMENTS_URL = 'https://measurements.tsdb.prod.bgchprod.info/'
LOCAL_TZ = ZoneInfo('Europe/London')
REFRESH_WITHIN = 300          # renew tokens this many seconds before they expire
REQUEST_TIMEOUT = 60
FINAL_AFTER_DAYS = 2          # a day's file is re-used without refetching once this old

# ─── Cognito SRP (the 3072-bit RFC 3526 group, as AWS Amplify uses) ──────────────────────
N_HEX = (
    'FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A0879'
    '8E3404DDEF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B'
    '0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA4836'
    '1C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804'
    'F1746C08CA18217C32905E462E36CE3BE39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6'
    '955817183995497CEA956AE515D2261898FA051015728E5A8AAAC42DAD33170D04507A33A85521ABDF1CBA64'
    'ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7ABF5AE8CDB0933D71E8C94E04A25619DCEE3D226'
    '1AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200CBBE117577A615D6C770988C0BAD946E2'
    '08E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF')
N = int(N_HEX, 16)
G = 2


def _hash_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest().zfill(64)


def _pad_hex(value) -> str:
    """Hex as Cognito/Amplify pads it: even length, with a leading 00 if the top bit is set."""
    h = value if isinstance(value, str) else format(value, 'x')
    if len(h) % 2:
        h = '0' + h
    elif h[0] in '89abcdefABCDEF':
        h = '00' + h
    return h


K = int(_hash_hex(bytes.fromhex('00' + N_HEX + '0' + format(G, 'x'))), 16)


class SrpSession:
    """One USER_SRP_AUTH attempt: holds the random a and computes the password claim."""

    def __init__(self, pool_id: str = USER_POOL_ID):
        self.pool_name = pool_id.split('_', 1)[1]
        while True:
            self.a = secrets.randbelow(N - 1) + 1
            self.A = pow(G, self.a, N)
            if self.A % N:
                break

    @property
    def srp_a(self) -> str:
        """SRP_A as InitiateAuth wants it (unpadded hex)."""
        return format(self.A, 'x')

    def _hkdf(self, user_id: str, password: str, b_value: int, salt_hex: str) -> bytes:
        if b_value % N == 0:
            raise HiveAuthError('Bad SRP_B from Cognito')
        u = int(_hash_hex(bytes.fromhex(_pad_hex(self.A) + _pad_hex(b_value))), 16)
        if u == 0:
            raise HiveAuthError('Bad SRP u value')
        up_hash = _hash_hex(f'{self.pool_name}{user_id}:{password}'.encode('utf-8'))
        x = int(_hash_hex(bytes.fromhex(_pad_hex(salt_hex) + up_hash)), 16)
        s = pow(b_value - K * pow(G, x, N), self.a + u * x, N)
        prk = hmac.new(bytes.fromhex(_pad_hex(format(u, 'x'))), bytes.fromhex(_pad_hex(s)),
                       hashlib.sha256).digest()
        return hmac.new(prk, b'Caldera Derived Key\x01', hashlib.sha256).digest()[:16]

    def claim(self, params: dict, password: str, now: datetime | None = None) -> dict:
        """ChallengeResponses for a PASSWORD_VERIFIER challenge."""
        user_id = params['USER_ID_FOR_SRP']
        now = now or datetime.now(timezone.utc)
        timestamp = re.sub(r' 0(\d) ', r' \1 ', now.strftime('%a %b %d %H:%M:%S UTC %Y'))
        key = self._hkdf(user_id, password, int(params['SRP_B'], 16), params['SALT'])
        secret_block = params['SECRET_BLOCK']
        msg = (self.pool_name.encode() + user_id.encode() + base64.standard_b64decode(secret_block)
               + timestamp.encode())
        signature = base64.standard_b64encode(hmac.new(key, msg, hashlib.sha256).digest()).decode()
        return {'TIMESTAMP': timestamp, 'USERNAME': user_id,
                'PASSWORD_CLAIM_SECRET_BLOCK': secret_block, 'PASSWORD_CLAIM_SIGNATURE': signature}


def device_verifier(group_key: str, device_key: str, password: str | None = None,
                    salt_hex: str | None = None) -> tuple[dict, str]:
    """ConfirmDevice's DeviceSecretVerifierConfig (as Amplify builds it) and the device password."""
    password = password or base64.standard_b64encode(secrets.token_bytes(40)).decode()
    salt_hex = _pad_hex(salt_hex or secrets.token_hex(16))
    full_hash = _hash_hex(f'{group_key}{device_key}:{password}'.encode('utf-8'))
    x = int(_hash_hex(bytes.fromhex(salt_hex + full_hash)), 16)
    verifier = pow(G, x, N)
    return ({'PasswordVerifier': base64.standard_b64encode(
                bytes.fromhex(_pad_hex(verifier))).decode(),
             'Salt': base64.standard_b64encode(bytes.fromhex(salt_hex)).decode()}, password)


class HiveAuthError(Exception):
    """Sign-in or token refresh rejected."""


def jwt_expiry(token: str) -> float:
    """Expiry (epoch seconds) from a JWT's payload, 0 if unreadable."""
    try:
        payload = token.split('.')[1]
        payload += '=' * (-len(payload) % 4)
        return float(json.loads(base64.urlsafe_b64decode(payload))['exp'])
    except (IndexError, KeyError, ValueError):
        return 0.0


def day_bounds_ms(day: date) -> tuple:
    """Local (Europe/London) start and end of a day as epoch ms, as the app sends them."""
    start = datetime(day.year, day.month, day.day, tzinfo=LOCAL_TZ)
    end = datetime.combine(day + timedelta(days=1), datetime.min.time(), LOCAL_TZ)
    return int(start.timestamp() * 1000), int(end.timestamp() * 1000) - 1


def day_is_final(day: date, today: date) -> bool:
    """True once a day is old enough that Hive won't add to it."""
    return (today - day).days >= FINAL_AFTER_DAYS


def series(device_data: dict, key: str) -> list:
    """[(utc datetime, value)] sorted, from one device's {key: {unix(ms or s): value}} map."""
    out = []
    for ts, v in (device_data.get(key) or {}).items():
        t = float(ts)
        if t > 1e11:
            t /= 1000
        out.append((datetime.fromtimestamp(t, timezone.utc), v))
    return sorted(out)


class HiveClient:  # pylint: disable=too-many-instance-attributes
    """Hive Cognito session plus the beekeeper and measurements calls, with a day-file cache."""
    def __init__(self, session: aiohttp.ClientSession, data_dir: str = 'hiveData', email: str = '',
                 *, prompt=input, secret_prompt=getpass.getpass):
        self.session = session
        self.data_dir = data_dir
        self.email = email
        self.prompt = prompt
        self.secret_prompt = secret_prompt
        self.tokens = {}
        self.api_calls = 0
        self.cache_hits = 0

    # ── session file ──
    @property
    def session_path(self):
        """Where the tokens are saved."""
        return os.path.join(self.data_dir, '.session.json')

    def _load_session(self):
        try:
            with open(self.session_path, encoding='utf-8') as f:
                self.tokens = json.load(f)
        except (FileNotFoundError, ValueError):
            self.tokens = {}

    def _save_session(self):
        os.makedirs(self.data_dir, exist_ok=True)
        fd = os.open(self.session_path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, 'w', encoding='utf-8') as f:
            json.dump(self.tokens, f)

    # ── Cognito ──
    async def _cognito(self, target: str, body: dict) -> dict:
        headers = {'Content-Type': 'application/x-amz-json-1.1',
                   'X-Amz-Target': f'AWSCognitoIdentityProviderService.{target}'}
        async with self.session.post(COGNITO_URL, data=json.dumps(body), headers=headers,
                                     timeout=aiohttp.ClientTimeout(total=REQUEST_TIMEOUT)) as resp:
            data = await resp.json(content_type=None)
            if resp.status != 200:
                raise HiveAuthError(f"{target}: {data.get('__type', resp.status)}: "
                                    f"{data.get('message', '')}")
            return data

    async def _store(self, result: dict):
        ar = result['AuthenticationResult']
        self.tokens['id'] = ar['IdToken']
        self.tokens['access'] = ar['AccessToken']
        if ar.get('RefreshToken'):
            self.tokens['refresh'] = ar['RefreshToken']
        device = ar.get('NewDeviceMetadata')
        if device:
            # The pool tracks devices: a refresh without this device's key is refused as
            # "Invalid Refresh Token", so confirm the device (as the app does) and keep its key.
            config, password = device_verifier(device['DeviceGroupKey'], device['DeviceKey'])
            await self._cognito('ConfirmDevice', {
                'AccessToken': ar['AccessToken'], 'DeviceKey': device['DeviceKey'],
                'DeviceSecretVerifierConfig': config, 'DeviceName': 'sunsynk-analysis'})
            self.tokens.update(device_key=device['DeviceKey'],
                               device_group_key=device['DeviceGroupKey'],
                               device_password=password)
        self._save_session()

    async def _refresh(self):
        params = {'REFRESH_TOKEN': self.tokens['refresh']}
        if self.tokens.get('device_key'):
            params['DEVICE_KEY'] = self.tokens['device_key']
        result = await self._cognito('InitiateAuth', {
            'AuthFlow': 'REFRESH_TOKEN_AUTH', 'ClientId': CLIENT_ID, 'AuthParameters': params})
        await self._store(result)

    async def _sign_in(self):
        email = self.email or self.prompt('Hive account email: ').strip()
        password = self.secret_prompt('Hive password: ')
        srp = SrpSession()
        result = await self._cognito('InitiateAuth', {
            'AuthFlow': 'USER_SRP_AUTH', 'ClientId': CLIENT_ID,
            'AuthParameters': {'USERNAME': email, 'SRP_A': srp.srp_a}})
        if result.get('ChallengeName') != 'PASSWORD_VERIFIER':
            raise HiveAuthError(f"Unexpected challenge {result.get('ChallengeName')}")
        result = await self._cognito('RespondToAuthChallenge', {
            'ChallengeName': 'PASSWORD_VERIFIER', 'ClientId': CLIENT_ID,
            'ChallengeResponses': srp.claim(result['ChallengeParameters'], password)})
        while 'AuthenticationResult' not in result:
            name = result.get('ChallengeName')
            if name not in ('SMS_MFA', 'SOFTWARE_TOKEN_MFA'):
                raise HiveAuthError(f'Unsupported challenge {name}')
            code = self.prompt('Hive sign-in code (SMS/authenticator): ').strip()
            key = 'SMS_MFA_CODE' if name == 'SMS_MFA' else 'SOFTWARE_TOKEN_MFA_CODE'
            username = result.get('ChallengeParameters', {}).get('USER_ID_FOR_SRP', email)
            result = await self._cognito('RespondToAuthChallenge', {
                'ChallengeName': name, 'ClientId': CLIENT_ID, 'Session': result['Session'],
                'ChallengeResponses': {'USERNAME': username, key: code}})
        await self._store(result)

    async def login(self):
        """Reuse the saved tokens, refreshing them if near expiry; sign in only if that fails."""
        self._load_session()
        if self.tokens.get('id') and jwt_expiry(self.tokens['id']) - time.time() > REFRESH_WITHIN:
            return
        if self.tokens.get('refresh'):
            try:
                await self._refresh()
                return
            except HiveAuthError as e:
                print(f'Hive token refresh rejected ({e}); signing in again')
        await self._sign_in()

    # ── data ──
    async def _get(self, url: str, bearer: bool, retry: bool = True):
        """GET with the ID token (raw for beekeeper, Bearer for measurements); renews once on 401/403."""
        token = self.tokens['id']
        headers = {'Authorization': f'Bearer {token}' if bearer else token,
                   'Accept': 'application/json',
                   'User-Agent': 'Mozilla/5.0 (Linux; Android 14) Hive'}
        async with self.session.get(url, headers=headers,
                                    timeout=aiohttp.ClientTimeout(total=REQUEST_TIMEOUT)) as resp:
            self.api_calls += 1
            text = await resp.text()
            status = resp.status
        if status in (401, 403) and retry:
            if self.tokens.get('refresh'):
                await self._refresh()
            else:
                await self._sign_in()
            return await self._get(url, bearer, retry=False)
        if status == 404 and 'no data found' in text:
            return {'devices': {}}
        if status != 200:
            raise RuntimeError(f'GET {url.split("?")[0]} -> HTTP {status}: {text[:200]}')
        return json.loads(text)

    async def products(self) -> list:
        """The account's Hive products (beekeeper /products)."""
        return await self._get(f'{BEEKEEPER_URL}/products', bearer=False)

    async def heating_ids(self) -> list:
        """History IDs of the heating zones. Measurements are kept against the boiler module (the
        heating product's parent / props.zone), not the product ID (that gives 404 "no data found")."""
        return [(p.get('props') or {}).get('zone') or p.get('parent') or p['id']
                for p in await self.products() if p.get('type') == 'heating']

    async def day_history(self, device_ids: list, day: date) -> dict:
        """Raw measurements for one local day (the app's Heating history day view)."""
        start, end = day_bounds_ms(day)
        url = (f'{MEASUREMENTS_URL}devices?devices={",".join(device_ids)}'
               f'&from={start}&to={end}&operation=avg')
        return await self._get(url, bearer=True)

    async def get_day(self, device_ids: list, day: date, today: date | None = None) -> dict:
        """One day's history, cached in {data_dir}/day-YYYY-MM-DD.json (re-used once final).

        Today is saved too (not final, so refetched next run) for comparisons with live sensors.
        """
        today = today or date.today()
        path = os.path.join(self.data_dir, f'day-{day.isoformat()}.json')
        if os.path.exists(path):
            with open(path, encoding='utf-8') as f:
                cached = json.load(f)
            if cached.get('final'):
                self.cache_hits += 1
                return cached
        data = await self.day_history(device_ids, day)
        out = {'date': day.isoformat(), 'final': day_is_final(day, today), 'data': data}
        if day <= today:
            os.makedirs(self.data_dir, exist_ok=True)
            with open(path, 'w', encoding='utf-8') as f:
                json.dump(out, f)
        return out


def load_day(data_dir: str, day: str) -> dict:
    """Network-free: {device_id: {key: [(utc datetime, value)]}} for one cached day ({} if none)."""
    path = os.path.join(data_dir, f'day-{day}.json')
    if not os.path.exists(path):
        return {}
    with open(path, encoding='utf-8') as f:
        devices = (json.load(f).get('data') or {}).get('devices') or {}
    return {dev: {k: series(v, k) for k in v} for dev, v in devices.items()}
