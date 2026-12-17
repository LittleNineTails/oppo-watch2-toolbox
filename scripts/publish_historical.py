#!/usr/bin/env python3
"""Publish verified, existing historical APKs as individual GitHub Releases.

Set GITHUB_TOKEN in the environment. Never commit the token or signing keys.
Example: python scripts/publish_historical.py 6.19.304 6.19.305 6.19.307
"""
import argparse
import csv
import hashlib
import os
from pathlib import Path
import sys
import time
import requests

ROOT = Path(__file__).resolve().parents[1]
REPO = os.getenv('GITHUB_REPOSITORY', 'LittleNineTails/oppo-watch2-toolbox')
API = f'https://api.github.com/repos/{REPO}'
INVENTORY = ROOT / 'docs' / 'release-inventory.csv'
NOTES_DIR = ROOT / 'docs' / 'releases'


def call(session, method, url, **kwargs):
    for attempt in range(4):
        try:
            response = session.request(method, url, timeout=90, **kwargs)
        except requests.RequestException:
            if attempt == 3:
                raise
            time.sleep(2 ** attempt)
            continue
        if response.status_code in (429, 500, 502, 503, 504) and attempt < 3:
            time.sleep(2 ** attempt)
            continue
        if not response.ok:
            raise RuntimeError(f'{method} {url}: HTTP {response.status_code}: {response.text[:400]}')
        return response.json() if response.content else None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('versions', nargs='+', help='version names, e.g. 6.19.307')
    args = parser.parse_args()
    token = os.getenv('GITHUB_TOKEN')
    if not token:
        raise SystemExit('GITHUB_TOKEN is required')
    with INVENTORY.open(newline='', encoding='utf-8') as fp:
        inventory = {row['file']: row for row in csv.DictReader(fp)}
    session = requests.Session()
    session.headers.update({'Authorization': f'Bearer {token}', 'Accept': 'application/vnd.github+json',
                            'X-GitHub-Api-Version': '2022-11-28', 'User-Agent': 'oppo-watch2-toolbox-publisher'})
    for version in args.versions:
        filename = f'NativeSettings-{version}.apk'
        row = inventory.get(filename)
        path = ROOT / 'dist' / filename
        if not row or not path.is_file():
            raise RuntimeError(f'Not in inventory or missing: {filename}')
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        if digest.lower() != row['sha256'].lower() or path.stat().st_size != int(row['bytes']):
            raise RuntimeError(f'Checksum/size mismatch: {filename}')
        tag = f'v{version}'
        notes_file = NOTES_DIR / f'{version}.md'
        if not notes_file.is_file():
            raise RuntimeError(f'Missing version notes: {notes_file}')
        notes = notes_file.read_text(encoding='utf-8')
        lookup = session.get(f'{API}/releases/tags/{tag}', timeout=30)
        if lookup.status_code == 404:
            release = call(session, 'POST', f'{API}/releases', json={
                'tag_name': tag, 'target_commitish': 'main', 'name': f'棕榈工具箱 {version}',
                'body': notes, 'draft': False, 'prerelease': True})
        elif lookup.ok:
            release = lookup.json()
            if release.get('body') != notes:
                release = call(session, 'PATCH', f'{API}/releases/{release["id"]}',
                               json={'body': notes, 'prerelease': True})
        else:
            raise RuntimeError(f'Release lookup HTTP {lookup.status_code}: {lookup.text[:400]}')
        if any(a['name'] == filename for a in release['assets']):
            print(f'EXISTS {tag} {release["html_url"]}')
            continue
        upload_url = release['upload_url'].split('{')[0]
        with path.open('rb') as fp:
            call(session, 'POST', upload_url, params={'name': filename}, data=fp,
                 headers={'Content-Type': 'application/vnd.android.package-archive'})
        print(f'PUBLISHED {tag} {release["html_url"]} sha256={digest}', flush=True)


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, requests.RequestException) as exc:
        print(f'ERROR: {exc}', file=sys.stderr)
        sys.exit(1)
