#!/usr/bin/env python3
"""
Proyecta TV - test sender.

Asks a Proyecta TV receiver to show this computer's screen. Sunshine must be
installed and running on this computer. This is a stand-in for the future
tray app, using only the Python standard library.

    python proyecta_cast.py list                      # needs: pip install zeroconf
    python proyecta_cast.py cast --tv 192.168.1.50
    python proyecta_cast.py stop --tv 192.168.1.50

The first time a TV connects to this computer it shows a 4-digit PIN. The
script asks for it and hands it to Sunshine through Sunshine's local web API,
using the Sunshine web UI username and password (prompted, or from the
SUNSHINE_USER / SUNSHINE_PASS environment variables).
"""

import argparse
import base64
import getpass
import json
import os
import socket
import ssl
import sys
import time
import urllib.error
import urllib.request

CONTROL_PORT = 47900
SERVICE_TYPE = "_proyecta._tcp.local."
SUNSHINE_API = "https://localhost:47990"


def control(tv, method, path, body=None, port=CONTROL_PORT, timeout=5):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(
        f"http://{tv}:{port}{path}", data=data, method=method,
        headers={"Content-Type": "application/json"})
    # Never send TV control traffic through a proxy
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read() or b"{}")
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


def _sunshine_opener():
    user = os.environ.get("SUNSHINE_USER") or input("Usuario de Sunshine: ")
    password = os.environ.get("SUNSHINE_PASS") or getpass.getpass("Contraseña de Sunshine: ")
    token = base64.b64encode(f"{user}:{password}".encode()).decode()
    # Sunshine uses a self-signed certificate; we only ever talk to localhost here.
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    opener = urllib.request.build_opener(
        urllib.request.ProxyHandler({}), urllib.request.HTTPSHandler(context=ctx))
    return opener, {"Content-Type": "application/json", "Authorization": f"Basic {token}"}


def find_pending_pairing(pairings, tv_address):
    """Picks the TV's request from Sunshine's pending pairings (GET /api/pin)."""
    match = [p for p in pairings if p.get("address", "").replace("::ffff:", "") == tv_address]
    if match:
        return match[0]["id"]
    # Only one device is pairing: it must be our TV even if the address is written differently
    if len(pairings) == 1:
        return pairings[0]["id"]
    return None


def pin_request_body(pairing_id, pin, device_name):
    """Since v2026.906 Sunshine needs the pairing id; older versions take only pin and name."""
    if pairing_id:
        return {"pairing_id": pairing_id, "pin": pin, "name": device_name}
    return {"pin": pin, "name": device_name}


def submit_pin_to_sunshine(pin, device_name, tv_address):
    """Recent Sunshine versions list pending pairings (GET /api/pin) and approve one by id;
    older ones have no list and approve whatever request is waiting."""
    opener, headers = _sunshine_opener()
    try:
        pairing_id = None
        legacy = False
        for _ in range(20):
            req = urllib.request.Request(f"{SUNSHINE_API}/api/pin", headers=headers)
            try:
                with opener.open(req, timeout=10) as resp:
                    pairings = json.loads(resp.read() or b"{}").get("pairings", [])
            except urllib.error.HTTPError as e:
                if e.code in (404, 405):
                    legacy = True
                    time.sleep(1.5)
                    break
                raise
            pairing_id = find_pending_pairing(pairings, tv_address)
            if pairing_id:
                break
            time.sleep(0.7)
        if not pairing_id and not legacy:
            print("Sunshine no recibió la solicitud de emparejamiento de la TV.")
            return False
        req = urllib.request.Request(
            f"{SUNSHINE_API}/api/pin", method="POST", headers=headers,
            data=json.dumps(pin_request_body(pairing_id, pin, device_name)).encode())
        with opener.open(req, timeout=60) as resp:
            return json.loads(resp.read() or b"{}").get("status") is True
    except urllib.error.HTTPError as e:
        print("Sunshine rechazó el usuario o la contraseña." if e.code == 401 else f"Sunshine respondió con error {e.code}.")
        return False
    except urllib.error.URLError as e:
        print(f"No se pudo contactar a Sunshine en {SUNSHINE_API}: {e.reason}")
        return False


def cmd_list(_args):
    try:
        from zeroconf import ServiceBrowser, Zeroconf
    except ImportError:
        sys.exit("Para buscar TVs instala zeroconf: pip install zeroconf  (o usa --tv IP)")

    found = {}

    class Listener:
        def add_service(self, zc, type_, name):
            info = zc.get_service_info(type_, name)
            if info:
                addrs = info.parsed_addresses()
                found[name] = (name.replace("." + SERVICE_TYPE, ""), addrs[0] if addrs else "?", info.port)

        def update_service(self, *a):
            pass

        def remove_service(self, *a):
            pass

    zc = Zeroconf()
    ServiceBrowser(zc, SERVICE_TYPE, Listener())
    print("Buscando TVs (3 s)...")
    time.sleep(3)
    zc.close()
    if not found:
        print("No se encontraron TVs. ¿Está abierta la app en la TV y en la misma red?")
    for name, addr, port in found.values():
        print(f"  {name:30s} {addr}:{port}")


def cmd_cast(args):
    status, body = control(args.tv, "POST", "/api/v1/cast",
                           {"sender": args.name, "port": args.sunshine_port, "app": args.app})
    if status not in (200, 202):
        sys.exit(f"La TV rechazó la solicitud ({status}): {body.get('message', body)}")

    print("Solicitud enviada. Esperando a la TV...")
    pin_sent = False
    deadline = time.time() + 120
    while time.time() < deadline:
        time.sleep(1)
        try:
            _, info = control(args.tv, "GET", "/api/v1/info")
        except (urllib.error.URLError, socket.timeout):
            continue
        state = info.get("state")
        if state == "pairing" and not pin_sent:
            pin = input("La TV muestra un PIN. Escríbelo aquí: ").strip()
            if submit_pin_to_sunshine(pin, info.get("name", "Proyecta TV"), args.tv):
                print("PIN entregado a Sunshine. Emparejando...")
            pin_sent = True
        elif state == "streaming":
            print("Transmitiendo. Para terminar: proyecta_cast.py stop --tv", args.tv)
            return
        elif state == "idle":
            sys.exit("No se pudo iniciar: " + info.get("lastError", "error desconocido"))
    sys.exit("La TV no respondió a tiempo.")


def cmd_stop(args):
    status, body = control(args.tv, "POST", "/api/v1/stop")
    print("Detenido." if status == 200 else f"Error {status}: {body.get('message', body)}")


def cmd_info(args):
    status, body = control(args.tv, "GET", "/api/v1/info")
    print(json.dumps(body, ensure_ascii=False, indent=2))


def cmd_screen(args):
    status, body = control(args.tv, "POST", "/api/v1/screen", {"mode": args.mode})
    print(f"Pantalla: {args.mode}" if status == 200 else f"Error {status}: {body.get('message', body)}")


def main():
    p = argparse.ArgumentParser(description="Emisor de prueba para Proyecta TV")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("list", help="buscar TVs en la red")
    c = sub.add_parser("cast", help="mostrar esta pantalla en una TV")
    c.add_argument("--tv", required=True, help="IP de la TV")
    c.add_argument("--name", default=socket.gethostname(), help="nombre que verá la TV")
    c.add_argument("--app", default="Desktop", help="app de Sunshine a mostrar")
    c.add_argument("--sunshine-port", type=int, default=47989)
    s = sub.add_parser("stop", help="dejar de mostrar la pantalla")
    s.add_argument("--tv", required=True)
    i = sub.add_parser("info", help="ver el estado de una TV (diagnóstico)")
    i.add_argument("--tv", required=True)
    sc = sub.add_parser("screen", help="poner la TV en negro, congelarla o volver a la imagen en vivo")
    sc.add_argument("--tv", required=True)
    sc.add_argument("mode", choices=["black", "freeze", "live"])
    args = p.parse_args()
    {"list": cmd_list, "cast": cmd_cast, "stop": cmd_stop, "info": cmd_info, "screen": cmd_screen}[args.cmd](args)


if __name__ == "__main__":
    main()
