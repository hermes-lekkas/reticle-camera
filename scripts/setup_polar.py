#!/usr/bin/env python3
"""
Reticle Pro — Polar.sh Organization & Product Configurator
===========================================================
Zero-dependency script that connects to your Polar.sh organization via an
Organization Access Token (POLAR_ACCESS_TOKEN), configures the "Reticle Pro"
(€3.99 one-time) product, attaches a License Key benefit (prefix RETICLE,
3 activations), creates a Checkout Link, and writes ONLY the public client
identifiers into nokt/local.properties.

SECURITY: POLAR_ACCESS_TOKEN is NEVER written to local.properties or the APK.

Usage:
  POLAR_ACCESS_TOKEN=polar_oat_... python3 nokt/scripts/setup_polar.py
  POLAR_ACCESS_TOKEN=polar_oat_... python3 nokt/scripts/setup_polar.py --sandbox
  POLAR_ACCESS_TOKEN=polar_oat_... python3 nokt/scripts/setup_polar.py --archive-others
"""

import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

PRODUCT_NAME = "Reticle Pro"
PRODUCT_DESC = (
    "One-time purchase unlocking Reticle Pro on Android: all 14 Cinema 3D LUTs, "
    "unlimited custom .cube LUT imports, RAW + LUT dual capture, Focus Peaking, "
    "False Color IRE, all 4 Optical EXIF Frames + signature, and Batch Darkroom Lab."
)
PRICE_CENTS_EUR = 399
LICENSE_PREFIX = "RETICLE"
ACTIVATION_LIMIT = 3


def api_request(base_url: str, token: str, method: str, path: str, payload=None):
    url = f"{base_url.rstrip('/')}{path}"
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Authorization", f"Bearer {token}")
    req.add_header("Accept", "application/json")
    req.add_header("User-Agent", "ReticleSetup/1.0")
    if data is not None:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        try:
            body = json.loads(raw)
        except Exception:
            body = {"raw": raw}
        raise RuntimeError(f"HTTP {e.code} {method} {path}: {json.dumps(body)}") from e


def update_local_properties(props_path: Path, updates: dict[str, str]):
    lines = props_path.read_text(encoding="utf-8").splitlines() if props_path.exists() else []
    remaining = dict(updates)
    out = []
    for line in lines:
        stripped = line.strip()
        matched_key = None
        for k in list(remaining.keys()):
            if stripped.startswith(f"{k}=") or stripped.startswith(f"# {k}=") or stripped.startswith(f"#{k}="):
                matched_key = k
                break
        if matched_key is not None:
            out.append(f"{matched_key}={remaining.pop(matched_key)}")
        else:
            out.append(line)
    for k, v in remaining.items():
        out.append(f"{k}={v}")
    props_path.write_text("\n".join(out) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description="Configure Polar.sh products & wire nokt/local.properties")
    parser.add_argument("--sandbox", action="store_true", help="Use https://sandbox-api.polar.sh instead of production")
    parser.add_argument("--org-id", default="", help="Optional Polar Organization ID (auto-detected if omitted)")
    parser.add_argument(
        "--archive-others",
        action="store_true",
        help="Archive existing non-Reticle products in the organization",
    )
    args = parser.parse_args()

    token = os.environ.get("POLAR_ACCESS_TOKEN", "").strip()
    if not token:
        print("ERROR: Set POLAR_ACCESS_TOKEN environment variable first.", file=sys.stderr)
        sys.exit(1)

    base_url = "https://sandbox-api.polar.sh" if args.sandbox else "https://api.polar.sh"
    print(f"Connecting to {base_url} ...")

    # 1. Resolve Organization
    org_id = args.org_id.strip()
    if not org_id:
        _, orgs = api_request(base_url, token, "GET", "/v1/organizations/")
        items = orgs.get("items", [])
        if not items:
            raise RuntimeError("No organizations found for this token.")
        org = items[0]
        org_id = org["id"]
        print(f"Organization: {org.get('name')} ({org_id})")

    # 2. Inspect existing products
    _, products_resp = api_request(base_url, token, "GET", f"/v1/products/?organization_id={org_id}&is_archived=false")
    existing_products = products_resp.get("items", [])
    reticle_product = next((p for p in existing_products if p.get("name", "").lower() == PRODUCT_NAME.lower()), None)

    if args.archive_others:
        for p in existing_products:
            if reticle_product and p["id"] == reticle_product["id"]:
                continue
            print(f"Archiving old product: {p.get('name')} ({p['id']})")
            api_request(base_url, token, "PATCH", f"/v1/products/{p['id']}", {"is_archived": True})

    # 3. Create or update "Reticle Pro" (€3.99 one-time)
    price_spec = [{"amount_type": "fixed", "price_amount": PRICE_CENTS_EUR, "price_currency": "eur"}]
    if reticle_product:
        print(f"Updating existing product: {PRODUCT_NAME} ({reticle_product['id']})")
        _, reticle_product = api_request(
            base_url,
            token,
            "PATCH",
            f"/v1/products/{reticle_product['id']}",
            {
                "name": PRODUCT_NAME,
                "description": PRODUCT_DESC,
                "prices": price_spec,
            },
        )
    else:
        print(f"Creating product: {PRODUCT_NAME} (€{PRICE_CENTS_EUR / 100:.2f} one-time)")
        _, reticle_product = api_request(
            base_url,
            token,
            "POST",
            "/v1/products/",
            {
                "name": PRODUCT_NAME,
                "description": PRODUCT_DESC,
                "organization_id": org_id,
                "recurring_interval": None,
                "prices": price_spec,
            },
        )
    product_id = reticle_product["id"]
    print(f"Product ready: {product_id}")

    # 4. Create or reuse License Keys benefit
    _, benefits_resp = api_request(base_url, token, "GET", f"/v1/benefits/?organization_id={org_id}&type=license_keys")
    benefits = benefits_resp.get("items", [])
    license_benefit = next(
        (b for b in benefits if "reticle" in b.get("description", "").lower()),
        benefits[0] if benefits else None,
    )
    if not license_benefit:
        print("Creating License Keys benefit (prefix RETICLE, 3 activations)...")
        _, license_benefit = api_request(
            base_url,
            token,
            "POST",
            "/v1/benefits/",
            {
                "type": "license_keys",
                "organization_id": org_id,
                "description": "Reticle Pro Android License Key",
                "properties": {
                    "prefix": LICENSE_PREFIX,
                    "activations": {
                        "limit": ACTIVATION_LIMIT,
                        "enable_customer_admin": True,
                    },
                },
            },
        )
    benefit_id = license_benefit["id"]
    print(f"License Key Benefit ready: {benefit_id}")

    # 5. Attach benefit to Reticle Pro product
    api_request(base_url, token, "POST", f"/v1/products/{product_id}/benefits", {"benefits": [benefit_id]})
    print("Attached License Key benefit to Reticle Pro.")

    # 6. Create or reuse public Checkout Link
    _, links_resp = api_request(base_url, token, "GET", f"/v1/checkout-links/?organization_id={org_id}")
    checkout_link = next(
        (
            lnk
            for lnk in links_resp.get("items", [])
            if any(p.get("id") == product_id for p in lnk.get("products", []))
            or lnk.get("product_id") == product_id
        ),
        None,
    )
    if not checkout_link:
        print("Creating public Checkout Link...")
        _, checkout_link = api_request(
            base_url,
            token,
            "POST",
            "/v1/checkout-links/",
            {
                "payment_processor": "stripe",
                "products": [product_id],
                "label": "Reticle Pro Android",
                "success_url": "nokt://activate",
            },
        )
    checkout_url = checkout_link.get("url", "")
    print(f"Checkout Link ready: {checkout_url}")

    # 7. Write ONLY public client identifiers into nokt/local.properties
    props_path = Path(__file__).resolve().parent.parent / "local.properties"
    update_local_properties(
        props_path,
        {
            "polar.org.id": org_id,
            "polar.benefit.id": benefit_id,
            "polar.checkout.url": checkout_url,
            "polar.api.base.url": base_url,
        },
    )
    print(f"\nUpdated {props_path} with public Polar.sh identifiers (no secrets stored).")
    print("Rebuild the APK now: cd nokt && ./gradlew assembleDirectDebug")


if __name__ == "__main__":
    main()
