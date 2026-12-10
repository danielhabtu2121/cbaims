#!/usr/bin/env python3
"""
Removes only the previously generated 7-prefix UAT users (preserving sysadmin
and all pre-existing users) and recreates the 91 UAT users (7 people x 13 roles)
with password 'password123'.
"""

import json
import subprocess
import urllib.error
import urllib.request

BASE = "http://127.0.0.1:8082/api"
ALL_SEGS = "Corporate Banking,MSME Banking,Retail Banking"

DELETE_SQL = (
    "DELETE FROM cims_user_org_assignments "
    "WHERE user_id IN (SELECT id FROM cims_users WHERE username ~ '^(henok|birhanu|shimelis|belay|sisay|selman|angesom)_'); "
    "DELETE FROM cims_users WHERE username ~ '^(henok|birhanu|shimelis|belay|sisay|selman|angesom)_';"
)

PEOPLE = [
    ("henok",   "Henok Girma",            "Henok.Girma@dashenbanksc.com",          "BR0101",  "Addis Ababa – East",  "Corporate Banking", "CONVENTIONAL"),
    ("birhanu", "Birhanu Tadesse Molla",  "birhanu.tadesse@dashenbanksc.com",      "BR0102",  "Addis Ababa – West",  "Corporate Banking", "CONVENTIONAL"),
    ("shimelis","Shimelis Belete Chebude","Shimelis.BeleteChebud@dashenbanksc.com", "BR0103",  "Addis Ababa – North", "MSME Banking",      "CONVENTIONAL"),
    ("belay",   "Belay Nugusa Hundera",   "belay.negusa@dashenbanksc.com",         "BR0104",  "Addis Ababa – South", "Retail Banking",    "CONVENTIONAL"),
    ("sisay",   "Sisay Yirgalem Dembel",  "Sisay.YrgalemDembel@dashenbanksc.com",  "BR0201",  "Adama District",      "Corporate Banking", "CONVENTIONAL"),
    ("selman",  "Selman Endris Mohammed", "",                                      "CBS-A04", "Addis Ababa – West",  "Corporate Banking", "IFB"),
    ("angesom", "Angesom W/Mariam",       "Angesom.WMariyam@dashenbanksc.com",     "BR0203",  "Hawassa District",    "Corporate Banking", "CONVENTIONAL"),
]

BRANCH_ROLES   = ["RO", "RM", "BRM", "BRMGR", "COLLDOCOFF", "MGRCOLLDOC"]
DISTRICT_ROLES = ["DISTDIR", "SRMGMT", "RISK", "COMPLIANCE", "AUDITOR"]
HO_ROLES       = ["HODEPT", "EXEC"]


def req(method: str, path: str, payload=None, token: str | None = None):
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    r = urllib.request.Request(f"{BASE}{path}", data=data, headers=headers, method=method)
    with urllib.request.urlopen(r, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def main():
    print("1. Removing only old 7-prefix UAT users (preserving sysadmin & others)...")
    subprocess.run(
        ["sudo", "docker", "exec", "-i", "cims-postgres-db", "psql", "-U", "cims_user", "-d", "cims_db_dev", "-c", DELETE_SQL],
        check=True,
    )

    print("2. Logging in as sysadmin...")
    token = req("POST", "/auth/login", {"identifier": "sysadmin", "password": "password123"})["token"]

    ok, fail = 0, 0
    for prefix, full_name, email, branch_code, district, primary_seg, ro_bt in PEOPLE:
        for role in BRANCH_ROLES + DISTRICT_ROLES + HO_ROLES:
            username = f"{prefix}_{role.lower()}"
            if role in BRANCH_ROLES:
                branch = branch_code
                dist = ""
                bt = ro_bt if role == "RO" else "ALL"
            elif role in DISTRICT_ROLES:
                branch = "Head Office"
                dist = district
                bt = "ALL"
            else:
                branch = "Head Office"
                dist = ""
                bt = "ALL"

            payload = {
                "username": username,
                "password": "password123",
                "fullName": full_name,
                "email": email,
                "role": role,
                "branch": branch,
                "district": dist,
                "segment": primary_seg,
                "segmentIds": ALL_SEGS,
                "bankingType": bt,
                "active": True,
            }
            try:
                res = req("POST", "/admin/users/save?adminUserId=sysadmin", payload, token=token)
                ok += 1
                print(f"[OK]  {username:<20} | {role:<10} | branch={res.get('branch')} | district={res.get('district') or '-'} | bt={res.get('bankingType')}")
            except urllib.error.HTTPError as e:
                fail += 1
                print(f"[ERR] {username:<20} | {e.code}: {e.read().decode('utf-8', 'ignore')}")
            except Exception as e:
                fail += 1
                print(f"[ERR] {username:<20} | {e}")

    print(f"\nDone: {ok} succeeded, {fail} failed.")


if __name__ == "__main__":
    main()
