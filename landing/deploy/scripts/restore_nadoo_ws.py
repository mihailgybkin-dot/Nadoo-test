#!/usr/bin/env python3
from pathlib import Path

p = Path("/etc/nginx/sites-available/nadoo.ru")
t = p.read_text(encoding="utf-8").replace("\r", "")
ws = """    location ^~ /c3ec18805ca2 {
        proxy_pass http://78.17.115.173:10086;
        proxy_http_version 1.1;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_read_timeout 7d;
        proxy_send_timeout 7d;
        proxy_buffering off;
        proxy_request_buffering off;
        client_max_body_size 0;
    }

""".replace("\r", "")
if "location ^~ /c3ec18805ca2 {" in t:
    print("ws-present")
else:
    needle = "    location ^~ /assets/"
    if needle not in t:
        raise SystemExit("assets missing")
    t = t.replace(needle, ws + needle, 1)
    p.write_text(t, encoding="utf-8")
    print("ws-restored")
print("10086", t.count("10086"), "10087", t.count("10087"))
