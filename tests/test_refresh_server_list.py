import unittest

from scripts.refresh_server_list import parse_servers, build_payload


class ParseServersTests(unittest.TestCase):
    def test_keeps_public_sstp_and_metadata(self):
        html = """
        <tr><td>Japan</td><td>SSTP Hostname</td>
        <td>public-vpn-1.opengw.net:443</td><td>12.5 Mbps</td>
        <td>7 sessions</td><td>Ping: 88 ms</td></tr>
        """
        rows = parse_servers(html)
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["host"], "public-vpn-1.opengw.net")
        self.assertEqual(rows[0]["port"], 443)
        self.assertEqual(rows[0]["sourceFamily"], "vpngate")
        self.assertEqual(rows[0]["throughputMbps"], 12.5)

    def test_rejects_non_public_relay(self):
        html = """
        <tr><td>Japan</td><td>SSTP Hostname</td>
        <td>vpn-1.opengw.net:443</td></tr>
        """
        self.assertEqual(parse_servers(html), [])

    def test_deduplicates_same_host_and_port(self):
        html = """
        <tr><td>Japan</td><td>SSTP Hostname</td>
        <td>PUBLIC-VPN-2.opengw.net:443</td></tr>
        <tr><td>Japan</td><td>SSTP Hostname</td>
        <td>public-vpn-2.opengw.net:443</td></tr>
        """
        self.assertEqual(len(parse_servers(html)), 1)

    def test_rejects_invalid_port(self):
        html = """
        <tr><td>Japan</td><td>SSTP Hostname</td>
        <td>public-vpn-3.opengw.net:70000</td></tr>
        """
        self.assertEqual(parse_servers(html), [])

    def test_payload_marks_provider_family(self):
        payload = build_payload([{
            "host": "public-vpn-1.opengw.net", "port": 443
        }])
        self.assertEqual(payload["sources"][0]["family"], "vpngate")
        self.assertTrue(payload["sources"][0]["independent"])


if __name__ == "__main__":
    unittest.main()
