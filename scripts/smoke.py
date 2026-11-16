#!/usr/bin/env python3
"""Check every service through the gateway; exits nonzero on any failed contract."""
import json, sys, urllib.request
base = sys.argv[1] if len(sys.argv) > 1 else 'http://localhost:8080'
for service in ['gateway','customer-service','banking-core','notification-service','reporting-service']:
    with urllib.request.urlopen(f'{base}/api/v1/platform/{service}', timeout=10) as response:
        data = json.load(response)
    assert data['service'] == service and data['stage'] == 'foundation', data
    print(f'PASS {service}')
