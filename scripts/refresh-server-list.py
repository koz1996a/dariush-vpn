#!/usr/bin/env python3
"""Refresh validated public SSTP relays from VPN Gate and supplementary collectors."""
import json, re, sys, urllib.request
from datetime import datetime, timezone
from html import unescape
from pathlib import Path

VPN_GATE_URL = "https://www.vpngate.net/en/"
F0RC3RUN_URL = "https://raw.githubusercontent.com/F0rc3Run/F0rc3Run/main/sstp-configs/sstp_with_country.txt"
DELTA_URL = "https://raw.githubusercontent.com/Delta-Kronecker/Vpn-Gate/main/sstp_hosts.txt"
HOST_RE = re.compile(r"(?i)^(?=.{4,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,}$")
ENDPOINT_RE = re.compile(r"(?i)\b((?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,})(?::(\d{1,5}))?\b")

def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "DariushVPN-ServerListBot/2.0", "Accept": "text/plain,text/html,*/*"})
    with urllib.request.urlopen(req, timeout=30) as response:
        return response.read().decode("utf-8", "replace")

def clean(value):
    value = re.sub(r"<[^>]*>", " ", value)
    return re.sub(r"\s+", " ", unescape(value)).strip()

servers = {}
def add(host, port, country, source, **metadata):
    host = host.lower().rstrip(".")
    try:
        port = int(port or 443)
    except (TypeError, ValueError):
        return
    labels = host.split(".")
    if (not HOST_RE.fullmatch(host) or host == "localhost" or host.endswith((".localhost", ".local"))
            or all(label.isdigit() for label in labels) or not 1 <= port <= 65535):
        return
    key = "{}:{}".format(host, port)
    item = servers.setdefault(key, {"host": host, "port": port, "country": (country or "Unknown")[:50], "sources": []})
    if source not in item["sources"]:
        item["sources"].append(source)
    for name, value in metadata.items():
        if value is not None and name not in item:
            item[name] = value

try:
    html = fetch(VPN_GATE_URL)
    parsed = 0
    for row in re.findall(r"<tr\b[^>]*>(.*?)</tr>", html, re.I | re.S):
        row_text = clean(row)
        # The first hostname in a VPN Gate row is often the general DDNS host;
        # SSTP requires the exact hostname printed after the explicit SSTP label.
        match = re.search(r"(?i)SSTP\s*Hostname\s*:\s*((?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,})(?::(\d{1,5}))?", row_text)
        if not match:
            continue
        cells = re.findall(r"<td\b[^>]*>(.*?)</td>", row, re.I | re.S)
        country = clean(cells[0]) if cells else "Unknown"
        throughput = re.search(r"([\d,.]+)\s*Mbps", row_text, re.I)
        sessions = re.search(r"([\d,]+)\s*sessions", row_text, re.I)
        ping = re.search(r"Ping:\s*(\d+)\s*ms", row_text, re.I)
        add(match.group(1), match.group(2), country, "vpngate",
            throughputMbps=float(throughput.group(1).replace(",", "")) if throughput else None,
            sessions=int(sessions.group(1).replace(",", "")) if sessions else None,
            sourcePingMs=int(ping.group(1)) if ping else None)
        parsed += 1
    print("VPN Gate SSTP rows parsed: {}".format(parsed))
except Exception as exc:
    print("VPN Gate fetch failed: {}".format(exc), file=sys.stderr)
# Delta-Kronecker is another cumulative VPN Gate collector/mirror.
try:
    for line in fetch(DELTA_URL).splitlines():
        match = ENDPOINT_RE.search(line)
        if match:
            add(match.group(1), match.group(2), "Unknown", "delta-kronecker-mirror")
except Exception as exc:
    print("Delta-Kronecker feed failed: {}".format(exc), file=sys.stderr)

# F0rc3Run is a collector/mirror, not an independent VPN network.
try:
    for line in fetch(F0RC3RUN_URL).splitlines():
        match = ENDPOINT_RE.search(line)
        if match:
            country = line[:match.start()].strip(" |\t") or "Unknown"
            add(match.group(1), match.group(2), country, "f0rc3run-mirror")
except Exception as exc:
    print("F0rc3Run feed failed: {}".format(exc), file=sys.stderr)

if not servers:
    print("No valid SSTP hosts parsed from any feed", file=sys.stderr)
    sys.exit(1)

payload = {
    "source": VPN_GATE_URL,
    "feeds": [
        {"name": "VPN Gate", "url": VPN_GATE_URL, "kind": "primary"},
        {"name": "F0rc3Run", "url": F0RC3RUN_URL, "kind": "collector-mirror"},
        {"name": "Delta-Kronecker", "url": DELTA_URL, "kind": "collector-mirror"}
    ],
    "updated_utc": datetime.now(timezone.utc).isoformat(),
    "servers": list(servers.values())[:500]
}
Path("servers.json").write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print("Wrote {} unique SSTP endpoints".format(len(payload["servers"])))
