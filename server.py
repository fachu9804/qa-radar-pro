#!/usr/bin/env python3
"""Servidor local ligero para abrir QA Radar Pro desde el móvil (LAN / Tailscale / Local)."""
import http.server
import socket
import socketserver
import sys
import os
import webbrowser

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8790
DIR = os.path.dirname(os.path.abspath(__file__))


def get_ips():
    ips = []
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if not ip.startswith("127.") and ip not in ips:
                ips.append(ip)
    except Exception:
        pass
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        if ip not in ips and not ip.startswith("127."):
            ips.insert(0, ip)
    except Exception:
        pass
    return ips


class QuietHandler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=DIR, **kwargs)

    def end_headers(self):
        self.send_header("Cache-Control", "no-store, must-revalidate")
        super().end_headers()


if __name__ == "__main__":
    os.chdir(DIR)
    socketserver.TCPServer.allow_reuse_address = True
    with socketserver.TCPServer(("0.0.0.0", PORT), QuietHandler) as httpd:
        print("\n=== QA Radar Pro — Servidor Móvil Activo ===")
        print(f"  Local PC : http://127.0.0.1:{PORT}/")
        for ip in get_ips():
            label = "Tailscale" if ip.startswith("100.") else "Red Wi-Fi"
            print(f"  {label:<9}: http://{ip}:{PORT}/")
        print("\nAbre el enlace de Red Wi-Fi o Tailscale en el navegador de tu móvil")
        print("y toca 'Añadir a pantalla de inicio' para usarla como app nativa.")
        print("Pulsa Ctrl+C para detener.\n")
        if "--open" in sys.argv:
            webbrowser.open(f"http://127.0.0.1:{PORT}/")
        try:
            httpd.serve_forever()
        except KeyboardInterrupt:
            print("\nServidor detenido.")
