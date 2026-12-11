"""Download Hive heating history (indoor temperature, target, boiler relay) into hiveData/.

Usage: python analysis/hivedata.py [config:path.json] [startDate:YYYY-MM-DD] [stopDate:YYYY-MM-DD]
                                   [dataDir:DIR] [probe:ON|OFF]

Settings: "hive" in config.json < config.local.json (git-ignored; put "email" there) < key:value args;
$HIVE_EMAIL beats config. The first run asks for the Hive password (and an SMS code if two-factor
is on); after that the saved refresh token in hiveData/.session.json is used.
Without a startDate it walks back from stopDate (default yesterday) until EMPTY_DAYS_STOP empty days.
probe:ON prints the keys and point counts of the newest day's response, to see what's available.
"""
import asyncio
import json
import os
import sys
from datetime import date, timedelta

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, PROJECT_ROOT)
os.chdir(PROJECT_ROOT)

import aiohttp  # noqa: E402  # pylint: disable=wrong-import-position

from analysis.hive_client import HiveClient  # noqa: E402  # pylint: disable=wrong-import-position

DEFAULTS = {'email': '', 'startDate': '', 'stopDate': '', 'dataDir': 'hiveData', 'probe': 'OFF'}
LOCAL_CONFIG = 'config.local.json'
EMPTY_DAYS_STOP = 14
EARLIEST = date(2015, 1, 1)
REQUEST_DELAY = 0.2


def _read_section(path):
    try:
        with open(path, encoding='utf-8') as f:
            return json.load(f).get('hive', {})
    except FileNotFoundError:
        return {}


def _load_settings(argv):
    config_path = 'config.json'
    overrides = {}
    canonical = {k.lower(): k for k in DEFAULTS}
    for arg in argv:
        key, sep, value = arg.partition(':')
        if not sep:
            continue
        if key.lower() == 'config':
            config_path = value
        elif key.lower() in canonical:
            overrides[canonical[key.lower()]] = value
        else:
            print(f'Ignoring unknown option: {key}')
    settings = {**DEFAULTS, **_read_section(config_path), **_read_section(LOCAL_CONFIG),
                **overrides}
    if os.environ.get('HIVE_EMAIL'):
        settings['email'] = os.environ['HIVE_EMAIL']
    return settings


def _points(day: dict) -> int:
    devices = (day.get('data') or {}).get('devices') or {}
    return sum(len(v or {}) for dev in devices.values() for v in dev.values()
               if isinstance(v, dict))


async def collect(settings, session=None, today=None):
    """Sign in, find the heating zone and fetch each day from stopDate back, caching day files."""
    today = today or date.today()
    stop = (date.fromisoformat(settings['stopDate']) if settings['stopDate']
            else today - timedelta(days=1))
    start = date.fromisoformat(settings['startDate']) if settings['startDate'] else None
    own = session is None
    session = session or aiohttp.ClientSession()
    try:
        client = HiveClient(session, settings['dataDir'], settings['email'])
        await client.login()
        ids = await client.heating_ids()
        if not ids:
            raise SystemExit('No heating product found on the Hive account')
        print(f'{len(ids)} heating zone(s)')
        day, empty, rows = stop, 0, []
        while day >= (start or EARLIEST):
            result = await client.get_day(ids, day, today)
            n = _points(result)
            if settings['probe'].upper() == 'ON' and day == stop:
                for v in ((result.get('data') or {}).get("devices") or {}).values():
                    print('  keys:', {k: (len(x) if isinstance(x, dict) else x)
                                      for k, x in v.items()})
                print(json.dumps(result.get('data'))[:600])
            rows.append((day, n))
            empty = empty + 1 if n == 0 else 0
            if start is None and empty >= EMPTY_DAYS_STOP:
                break
            day -= timedelta(days=1)
            await asyncio.sleep(REQUEST_DELAY)
        have = [d for d, n in rows if n]
        if have:
            print(f'Days with data: {len(have)}, {min(have)} .. {max(have)}')
        print(f'{client.api_calls} API calls, {client.cache_hits} days from cache')
    finally:
        if own:
            await session.close()


def main(argv):
    """CLI entry point."""
    asyncio.run(collect(_load_settings(argv)))


if __name__ == '__main__':
    main(sys.argv[1:])
