#!/usr/bin/env python3
"""Refresh the explicitly public SSTP subset from VPN Gate.

Parsing is kept side-effect free so it can be unit-tested without network access.
Mirrors of VPN Gate must be registered under the same source_family; they are
never counted as independent providers.
"""
import json
import re
import sys
import urllib.request
from datetime import datetime, timezone
from html import unescape
from pathlib import Path

SOURCE_ID = "vpngate_official"
SOURCE_FAMILY = "vpngate"
SOURCE_URL = "https://www.vpngate.net/en/"
USER_AGENT = "DariushVPN-ServerListBot/1.1"
HOST_RE = re.compile(
    r"(?<![a-z0-9.-])([a-z0-9](?:[a-z0-9.-]*[a-z0-9])?\\.opengw\\.net)(?::(\\d{1,5}))?",
    re.I,
)


def clean(value):
    value = re.sub(r"<[^>]*>", " ", value)
    return re.sub(r"\\s+", " ", unescape(value)).strip()


def parse_servers(html, source_url=SOURCE_URL):
    """Parse SSTP rows; deduplicate by normalized hostname and port."""
    servers = {}
    for row in re.findall(r"<tr\\b[^>]*>(.*?)</tr>", html, re.I | re.S):
        if not re.search(r"SSTP\\s*Hostname", row, re.I):
            continue
        match = HOST_RE.search(row)
        if not match:
            continue
        host = match.group(1).lower().rstrip(".")
        # Only VPN Gate relays explicitly labelled public are eligible.
        if not host.startswith("public-"):
            continue
        port = int(match.group(2) or 443)
        if not 1 <= port <= 65535:
            continue
        key = f"{host}:{port}"
        if key in servers:
            continue

        cells = re.findall(r"<td\\b[^>]*>(.*?)</td>", row, re.I | re.S)
        country = clean(cells[0])[:50] if cells else "Unknown"
        item = {
            "host": host,
            "port": port,
            "country": country,
            "sourceId": SOURCE_ID,
            "sourceFamily": SOURCE_FAMILY,
            "sourceUrl": source_url,
        }
        throughput = re.search(r"([\\d,.]+)\\s*Mbps", row, re.I)
        sessions = re.search(r"([\\d,]+)\\s*sessions", row, re.I)
        ping = re.search(r"Ping:\\s*(\\d+)\\s*ms", row, re.I)
        if throughput:
            item["throughputMbps"] = float(throughput.group(1).replace(",", ""))
        if sessions:
            item["sessions"] = int(sessions.group(1).replace(",", ""))
        if ping:
            item["sourcePingMs"] = int(ping.group(1))
        servers[key] = item
    return list(servers.values())


def fetch_html(url=SOURCE_URL):
    request = urllib.request.Request(url, headers={
        "User-Agent": USER_AGENT,
        "Accept": "text/html,application/xhtml+xml",
    })
    with urllib.request.urlopen(request, timeout=30) as response:
        return response.read().decode("utf-8", "replace")


def build_payload(servers):
    if not servers:
        raise ValueError("No eligible SSTP hosts parsed from VPN Gate page")
    return {
        "source": SOURCE_URL,
        "sources": [{
            "id": SOURCE_ID,
            "family": SOURCE_FAMILY,
            "url": SOURCE_URL,
            "independent": True,
        }],
        "updated_utc": datetime.now(timezone.utc).isoformat(),
        "servers": servers[:300],
        "policy": (
            "Only explicitly public VPN Gate SSTP relays are retained. "
            "Mirrors belong to the same source family and are not independent sources. "
            "TCP/TLS reachability does not prove SSTP authentication."
        ),
    }


def main():
    try:
        servers = parse_servers(fetch_html())
        payload = build_payload(servers)
    except Exception as exc:
        print(f"Server refresh failed: {exc}", file=sys.stderr)
        return 1
    Path("servers.json").write_text(
        json.dumps(payload, ensure_ascii=False, indent=2) + "\\n",
        encoding="utf-8",
    )
    print(f"Wrote {len(servers)} unique public SSTP servers from {SOURCE_ID}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
