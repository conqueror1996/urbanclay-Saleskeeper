"""One-time helper: turns a Zoho 'Self Client' code into the refresh token the worker needs.
Run:  python zoho_connect.py   (see README step 7)"""
import requests

print("Zoho CRM connection (India data centre)\n")
client_id = input("Client ID: ").strip()
client_secret = input("Client Secret: ").strip()
code = input("Generated code (valid 10 minutes): ").strip()

r = requests.post("https://accounts.zoho.in/oauth/v2/token", params={
    "grant_type": "authorization_code", "client_id": client_id,
    "client_secret": client_secret, "code": code,
}, timeout=30)
data = r.json()
if "refresh_token" not in data:
    print("\nDid not work:", data, "\nGenerate a new code and try again within 10 minutes.")
else:
    print("\nSuccess. Paste these three lines into worker/.env and set ZOHO_ENABLED=true:\n")
    print(f"ZOHO_CLIENT_ID={client_id}")
    print(f"ZOHO_CLIENT_SECRET={client_secret}")
    print(f"ZOHO_REFRESH_TOKEN={data['refresh_token']}")
input("\nPress Enter to close")
