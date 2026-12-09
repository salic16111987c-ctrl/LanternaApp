#!/usr/bin/env python3
"""TechCell R72: ponte de laboratório, fila volátil, HTTPS e envelopes opacos.
Um processo por loja de teste. Nunca usar dados reais nesta fase.
"""
import base64
import hmac
import json
import os
import re
import ssl
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX_BODY = 2 * 1024 * 1024
MAX_QUEUE = 32
MAX_BYTES = 16 * 1024 * 1024
TTL = 180
DELIVERED_TTL = 15
LEASE = 40
ID = re.compile(r"[0-9a-f]{32}")
BOX = re.compile(r"[A-Za-z0-9+/=]+")
TOKEN = re.compile(r"[0-9a-f]{64}")
lock = threading.Lock()
jobs = {}
master_token = os.environ.get("TECHCELL_MASTER_TOKEN", "")
caixa_token = os.environ.get("TECHCELL_CAIXA_TOKEN", "")

def purge(now):
    for key in list(jobs):
        job = jobs[key]
        if now - job["created"] > TTL or ("delivered" in job and now-job["delivered"] > DELIVERED_TTL):
            del jobs[key]

class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"
    def log_message(self, fmt, *args):
        pass
    def setup(self):
        super().setup()
        self.connection.settimeout(12)
    def reply(self, status, data):
        raw = json.dumps(data, separators=(",", ":")).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)
    def do_POST(self):
        role = {"/submit": caixa_token, "/result": caixa_token,
                "/take": master_token, "/finish": master_token}.get(self.path)
        if role is None:
            return self.reply(404, {"error":"not_found"})
        if not hmac.compare_digest(self.headers.get("Authorization","").encode("utf-8"), ("Bearer "+role).encode("utf-8")):
            return self.reply(401, {"error":"unauthorized"})
        try:
            n = int(self.headers.get("Content-Length","0"))
            if not 0 < n <= MAX_BODY:
                return self.reply(413, {"error":"size"})
            data = json.loads(self.rfile.read(n))
            if not isinstance(data, dict):
                raise ValueError("object")
            key = "" if self.path == "/take" else data.get("id","")
            box = data.get("box","")
            if self.path != "/take" and (not isinstance(key,str) or not ID.fullmatch(key)):
                raise ValueError("id")
            if self.path in ("/submit","/finish"):
                if not isinstance(box,str) or not 32 <= len(box) <= MAX_BODY-256 or not BOX.fullmatch(box):
                    raise ValueError("box")
                base64.b64decode(box, validate=True)
        except (ValueError, TypeError, OSError):
            return self.reply(400, {"error":"invalid"})
        now = time.monotonic()
        with lock:
            purge(now)
            job = jobs.get(key)
            used = sum(len(j["box"])+len(j.get("result","")) for j in jobs.values())
            if self.path == "/submit":
                if job:
                    status, out = (200,{"state":"accepted"}) if job["box"]==box else (409,{"error":"id_conflict"})
                elif len(jobs)>=MAX_QUEUE or used+len(box)>MAX_BYTES:
                    status,out=429,{"error":"busy"}
                else:
                    jobs[key]={"box":box,"created":now,"lease":0}
                    status,out=200,{"state":"accepted"}
            elif self.path == "/take":
                status,out=200,{"state":"empty"}
                for k,j in jobs.items():
                    if "result" not in j and j["lease"]<=now:
                        j["lease"]=now+LEASE
                        out={"state":"job","id":k,"box":j["box"]}
                        break
            elif self.path == "/finish":
                if not job:
                    status,out=404,{"error":"expired"}
                elif "result" in job:
                    status,out=200,{"state":"done"}
                elif used+len(box)>MAX_BYTES:
                    status,out=429,{"error":"busy"}
                else:
                    job["result"]=box
                    status,out=200,{"state":"done"}
            else:
                if not job:
                    status,out=404,{"error":"expired"}
                elif "result" in job:
                    job.setdefault("delivered", now)
                    status,out=200,{"state":"done","box":job["result"]}
                else:
                    status,out=200,{"state":"pending"}
        return self.reply(status,out)

def main():
    if not TOKEN.fullmatch(master_token) or not TOKEN.fullmatch(caixa_token) or master_token==caixa_token:
        raise SystemExit("Configure dois tokens hex distintos de 64 caracteres.")
    server = ThreadingHTTPServer(("0.0.0.0", int(os.environ.get("PORT","8443"))),Handler)
    server.daemon_threads=True
    tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version=ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(os.environ["TLS_CERT"],os.environ["TLS_KEY"])
    server.socket=tls.wrap_socket(server.socket,server_side=True)
    print("Ponte TechCell R72 ativa (laboratório, sem persistência).",flush=True)
    server.serve_forever()

if __name__=="__main__":
    main()
