#!/usr/bin/env python3
"""Refresh the public SSTP subset from VPN Gate into servers.json."""
import json
import re
import sys
import urllib.request
from html import unescape
from pathlib import Path

URL = "https://www.vpngate.net/en/"
REQ = urllib.request.Request(URL, headers={
    "User-Agent": "DariushVPN-ServerListBot/1.0",
    "Accept": "text/html,application/xhtml+xml",
})
with urllib.request.urlopen(REQ, timeout=30) as response:
    html = response.read().decode("utf-8", "replace")

def clean(value):
    value = re.sub(r"<[^>]*>", " ", value)
    return re.sub(r"\s+", " ", unescape(value)).strip()

servers = {}
for row in re.findall(r"<tr\b[^>]*>(.*?)</tr>", html, re.I | re.S):
    if not re.search(r"SSTP\s*Hostname", row, re.I):
        continue
    match = re.search(r"([a-z0-9](?:[a-z0-9.-]*[a-z0-9])?\.opengw\.net)(?::(\d{1,5}))?", row, re.I)
    if not match:
        continue
    host = match.group(1).lower()
    # Dariush policy: retain only explicitly Public VPN Gate relays.
    if "public" not in host:
        continue
    port = int(match.group(2) or 443)
    if not 1 <= port <= 65535:
        continue
    cells = re.findall(r"<td\b[^>]*>(.*?)</td>", row, re.I | re.S)
    country = clean(cells[0])[:50] if cells else "Unknown"
    throughput_match = re.search(r"([\d,.]+)\s*Mbps", row, re.I)
    sessions_match = re.search(r"([\d,]+)\s*sessions", row, re.I)
    ping_match = re.search(r"Ping:\s*(\d+)\s*ms", row, re.I)
    item = {"host": host, "port": port, "country": country}
    if throughput_match:
        item["throughputMbps"] = float(throughput_match.group(1).replace(",", ""))
    if sessions_match:
        item["sessions"] = int(sessions_match.group(1).replace(",", ""))
    if ping_match:
        item["sourcePingMs"] = int(ping_match.group(1))
    servers[f"{host}:{port}"] = item

if not servers:
    print("No SSTP hosts parsed from VPN Gate page", file=sys.stderr)
    sys.exit(1)

payload = {
    "source": URL,
    "updated_utc": __import__("datetime").datetime.now(__import__("datetime").timezone.utc).isoformat(),
    "servers": list(servers.values())[:300],
}
Path("servers.json").write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"Wrote {len(payload['servers'])} SSTP servers")
