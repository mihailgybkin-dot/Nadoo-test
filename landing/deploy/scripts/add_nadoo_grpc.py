#!/usr/bin/env python3
from pathlib import Path

p = Path("/etc/nginx/sites-available/nadoo.ru")
t = p.read_text(encoding="utf-8").replace("\r", "")
if "location ^~ /c3ec18805ca2g" in t:
    print("grpc-present")
else:
    block = """    location ^~ /c3ec18805ca2g {
        grpc_pass grpc://78.17.115.173:10088;
        grpc_set_header Host $host;
        grpc_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        grpc_read_timeout 7d;
        grpc_send_timeout 7d;
        grpc_socket_keepalive on;
        client_max_body_size 0;
    }

""".replace("\r", "")
    needle = "    location ^~ /c3ec18805ca2 {"
    if needle not in t:
        needle = "    location ^~ /assets/"
    if needle not in t:
        raise SystemExit("needle missing")
    t = t.replace(needle, block + needle, 1)
    p.write_text(t, encoding="utf-8")
    print("grpc-added")
print("10088", t.count("10088"), "10086", t.count("10086"))
