#!/usr/bin/env python3
"""Checks the rendered manifests for mistakes that schema validation cannot see.

    kustomize build deploy/k8s/base | python3 scripts/validate_k8s.py [deploy/k8s/secrets.env.example]

Needs PyYAML. Exit code 0 and "OK" when everything is consistent.
"""
import re
import sys

import yaml

docs = [d for d in yaml.safe_load_all(sys.stdin) if d]
errors = []

by_kind = {}
for d in docs:
    by_kind.setdefault(d["kind"], {})[d["metadata"]["name"]] = d

config_keys = set(by_kind["ConfigMap"]["quickbite-config"]["data"])
secret_keys = set()
secret_file = sys.argv[1] if len(sys.argv) > 1 else None
if secret_file:
    for line in open(secret_file):
        m = re.match(r"^#?\s*([A-Z][A-Z0-9_]+)=", line)
        if m:
            secret_keys.add(m.group(1))

services = by_kind.get("Service", {})
workloads = {**by_kind.get("Deployment", {}), **by_kind.get("StatefulSet", {})}

for name, w in workloads.items():
    pod = w["spec"]["template"]
    labels = pod["metadata"]["labels"]
    selector = w["spec"]["selector"]["matchLabels"]
    if any(labels.get(k) != v for k, v in selector.items()):
        errors.append(f"{name}: selector does not match the pod labels")
    if name not in services:
        errors.append(f"{name}: no Service with the same name")
    else:
        sel = services[name]["spec"]["selector"]
        if any(labels.get(k) != v for k, v in sel.items()):
            errors.append(f"{name}: Service selector does not match the pod labels")
        port_names = {p["name"] for c in pod["spec"]["containers"] for p in c.get("ports", [])}
        for p in services[name]["spec"]["ports"]:
            if p["targetPort"] not in port_names:
                errors.append(f"{name}: Service targets port '{p['targetPort']}', the container declares {sorted(port_names)}")
    for c in pod["spec"]["containers"]:
        for e in c.get("env", []):
            ref = e.get("valueFrom", {})
            if "configMapKeyRef" in ref and ref["configMapKeyRef"]["key"] not in config_keys:
                errors.append(f"{name}: env {e['name']} reads missing ConfigMap key {ref['configMapKeyRef']['key']}")
            if "secretKeyRef" in ref and secret_file and ref["secretKeyRef"]["key"] not in secret_keys:
                errors.append(f"{name}: env {e['name']} reads Secret key {ref['secretKeyRef']['key']} that secrets.env.example does not list")
            for v in [e.get("value", "")]:
                for host in re.findall(r"//([a-z0-9-]+):\d+", v):
                    if host not in services:
                        errors.append(f"{name}: env {e['name']} points at host '{host}' which is not a Service")
        for p in c.get("startupProbe", {}), c.get("readinessProbe", {}), c.get("livenessProbe", {}):
            port = p.get("httpGet", {}).get("port") or p.get("tcpSocket", {}).get("port")
            if port and port not in {cp["name"] for cp in c.get("ports", [])}:
                errors.append(f"{name}: probe uses port '{port}' that the container does not declare")
    for ic in pod["spec"].get("initContainers", []):
        script = " ".join(ic.get("command", []))
        m = re.search(r"for t in ([^;]+);", script)
        for target in (m.group(1).split() if m else []):
            host = target.split(":")[0]
            if host not in services:
                errors.append(f"{name}: init container waits for '{host}' which is not a Service")

# every Spring service needs the same saga mode source: they must all read the one ConfigMap key
for name in ("order-service", "catalog-service", "payment-service"):
    keys = {e["name"]: e for e in workloads[name]["spec"]["template"]["spec"]["containers"][0]["env"]}
    ref = keys.get("SAGA_MODE", {}).get("valueFrom", {}).get("configMapKeyRef", {})
    if ref.get("key") != "SAGA_MODE":
        errors.append(f"{name}: SAGA_MODE must come from the shared ConfigMap")

for hpa_name, hpa in by_kind.get("HorizontalPodAutoscaler", {}).items():
    target = hpa["spec"]["scaleTargetRef"]["name"]
    if target not in by_kind.get("Deployment", {}):
        errors.append(f"HPA {hpa_name}: target Deployment {target} does not exist")
    elif "replicas" in by_kind["Deployment"][target]["spec"]:
        errors.append(f"Deployment {target} sets replicas although an HPA owns the count")

if errors:
    print("\n".join("ERROR " + e for e in errors))
    sys.exit(1)
print(f"OK: {len(workloads)} workloads, {len(services)} services, {len(by_kind.get('HorizontalPodAutoscaler', {}))} autoscalers")
