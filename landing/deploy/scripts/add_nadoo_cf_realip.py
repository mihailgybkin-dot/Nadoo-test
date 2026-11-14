#!/usr/bin/env python3
from pathlib import Path

INC = Path("/etc/nginx/cloudflare-realip.conf")
INC.write_text(
    """# Cloudflare real IP
set_real_ip_from 173.245.48.0/20;
set_real_ip_from 103.21.244.0/22;
set_real_ip_from 103.22.200.0/22;
set_real_ip_from 103.31.4.0/22;
set_real_ip_from 141.101.64.0/18;
set_real_ip_from 108.162.192.0/18;
set_real_ip_from 190.93.240.0/20;
set_real_ip_from 188.114.96.0/20;
set_real_ip_from 197.234.240.0/22;
set_real_ip_from 198.41.128.0/17;
set_real_ip_from 162.158.0.0/15;
set_real_ip_from 104.16.0.0/13;
set_real_ip_from 104.24.0.0/14;
set_real_ip_from 172.64.0.0/13;
set_real_ip_from 131.0.72.0/22;
real_ip_header CF-Connecting-IP;
real_ip_recursive on;
""",
    encoding="utf-8",
)
p = Path("/etc/nginx/sites-available/nadoo.ru")
t = p.read_text(encoding="utf-8").replace("\r", "")
needle = "    root /var/www/nadoo/landing;"
inc = "    include /etc/nginx/cloudflare-realip.conf;\n"
if "cloudflare-realip.conf" in t:
    print("realip-present")
elif needle not in t:
    raise SystemExit("root needle missing")
else:
    t = t.replace(needle, inc + needle, 1)
    p.write_text(t, encoding="utf-8")
    print("realip-added")
