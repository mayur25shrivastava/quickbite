#!/usr/bin/env python3
"""Static checks for Phase 7 configs: YAML/JSON well-formed, every PromQL expression parses, dashboard structure sane."""
import json, pathlib, re, sys, yaml
import promql_parser

root = pathlib.Path(__file__).resolve().parent.parent
errors, n_expr = [], 0


def check_promql(where, expr):
    global n_expr
    # Grafana variables / template functions are not PromQL.
    e = expr.replace("$application", "x")
    try:
        promql_parser.parse(e)
        n_expr += 1
    except Exception as ex:
        errors.append(f"{where}: {ex}\n   {expr}")


for f in ["docker-compose.yml", "infra/prometheus/prometheus.yml", "infra/loki/loki-config.yml",
          "infra/grafana/provisioning/datasources/datasources.yml", "infra/grafana/provisioning/dashboards/dashboards.yml"]:
    yaml.safe_load((root / f).read_text())
for f in (root / "infra/prometheus/targets").glob("*.yml*"):
    t = yaml.safe_load(f.read_text())
    assert len(t) == 9, f
    for g in t:
        assert g["targets"] and g["labels"]["service"]

alerts = yaml.safe_load((root / "infra/prometheus/alerts.yml").read_text())
names = set()
for g in alerts["groups"]:
    for r in g["rules"]:
        assert r["alert"] not in names, "duplicate " + r["alert"]
        names.add(r["alert"])
        assert r["labels"]["severity"] and r["annotations"]["summary"]
        check_promql("alert " + r["alert"], r["expr"])

uids = set()
for f in sorted((root / "infra/grafana/dashboards").glob("*.json")):
    d = json.loads(f.read_text())
    assert d["uid"] not in uids; uids.add(d["uid"])
    ids = [p["id"] for p in d["panels"]]
    assert len(ids) == len(set(ids)), f"duplicate panel ids in {f.name}"
    for p in d["panels"]:
        g = p["gridPos"]
        assert g["x"] + g["w"] <= 24, f"{f.name}/{p['title']} sticks out of the 24 column grid"
        assert p["datasource"]["uid"] in ("prometheus", "loki")
        for t in p["targets"]:
            if p["datasource"]["uid"] == "prometheus":
                check_promql(f"{f.name}/{p['title']}", t["expr"])
            else:
                assert t["expr"].startswith(("{", "sum", "count")), t["expr"]
                assert t["expr"].count("{") == t["expr"].count("}")
    # overlap check
    for i, a in enumerate(d["panels"]):
        for b in d["panels"][i + 1:]:
            A, B = a["gridPos"], b["gridPos"]
            if A["x"] < B["x"] + B["w"] and B["x"] < A["x"] + A["w"] and A["y"] < B["y"] + B["h"] and B["y"] < A["y"] + A["h"]:
                errors.append(f"{f.name}: panels overlap: {a['title']} / {b['title']}")

compose = yaml.safe_load((root / "docker-compose.yml").read_text())
for s in ("prometheus", "loki", "alloy", "grafana", "otel-collector", "jaeger"):
    assert compose["services"][s]["profiles"] == ["observability"]
for v in ("promdata", "lokidata", "alloydata", "grafanadata"):
    assert v in compose["volumes"]

# Phase 7b: tracing config
otel = yaml.safe_load((root / "infra/otel/otel-collector.yml").read_text())
pipeline = otel["service"]["pipelines"]["traces"]
assert pipeline["receivers"] == ["otlp"] and pipeline["exporters"] == ["otlp/jaeger"]
for comp in pipeline["processors"]:
    assert comp in otel["processors"], comp
assert "otlp/jaeger" in otel["exporters"]
ds = yaml.safe_load((root / "infra/grafana/provisioning/datasources/datasources.yml").read_text())["datasources"]
uids_ds = {d["uid"] for d in ds}
assert {"prometheus", "loki", "jaeger"} <= uids_ds, uids_ds
loki_ds = next(d for d in ds if d["uid"] == "loki")
assert loki_ds["jsonData"]["derivedFields"][0]["datasourceUid"] in uids_ds
for svc in ("api-gateway", "auth-service", "catalog-service", "order-service", "payment-service", "delivery-service", "notification-service", "ai-service", "search-service"):
    env = compose["services"][svc]["environment"]
    assert "OTLP_TRACING_ENDPOINT" in env and "TRACING_SAMPLING_PROBABILITY" in env, svc
    app = yaml.safe_load((root / svc / "src/main/resources/application.yml").read_text())
    assert "tracing" in app["management"] and "otlp" in app["management"], svc
    assert app["management"]["observations"]["enable"]["tasks"]["scheduled"]["execution"] is False, svc
    if svc in ("catalog-service", "order-service", "payment-service", "delivery-service", "notification-service", "ai-service", "search-service"):
        k = app["spring"]["kafka"]
        assert k["template"]["observation-enabled"] and k["listener"]["observation-enabled"], svc
    pom = (root / svc / "pom.xml").read_text()
    assert "micrometer-tracing-bridge-otel" in pom and "opentelemetry-exporter-otlp" in pom, svc
assert yaml.safe_load((root / "api-gateway/src/main/resources/application.yml").read_text())["spring"]["reactor"]["context-propagation"] == "auto"
for svc in ("catalog-service", "order-service", "payment-service", "delivery-service", "ai-service"):
    migs = sorted((root / svc / "src/main/resources/db/migration").glob("V*.sql"))
    nums = [int(m.name.split("__")[0][1:]) for m in migs]
    assert len(nums) == len(set(nums)), f"duplicate migration version in {svc}"
    assert any("traceparent" in m.read_text() for m in migs), svc

print(f"{n_expr} PromQL expressions parsed, {len(names)} alerts, {len(uids)} dashboards")
if errors:
    print("\n".join(errors)); sys.exit(1)
print("OK")
