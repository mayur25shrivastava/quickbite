#!/usr/bin/env python3
"""Generates the Grafana dashboards in infra/grafana/dashboards (JSON is unreadable by hand; edit here, then re-run)."""
import json, pathlib

OUT = pathlib.Path(__file__).resolve().parent.parent / "infra/grafana/dashboards"
PROM = {"type": "prometheus", "uid": "prometheus"}
LOKI = {"type": "loki", "uid": "loki"}
_id = [0]


def panel(title, exprs, x, y, w=8, h=8, unit="short", kind="timeseries", ds=PROM, desc=None, stack=False):
    _id[0] += 1
    targets = [{"refId": chr(65 + i), "expr": e if isinstance(e, str) else e[0],
                "legendFormat": "" if isinstance(e, str) else e[1], "datasource": ds}
               for i, e in enumerate(exprs)]
    p = {"id": _id[0], "title": title, "type": kind, "datasource": ds, "targets": targets,
         "gridPos": {"x": x, "y": y, "w": w, "h": h},
         "fieldConfig": {"defaults": {"unit": unit}, "overrides": []}}
    if desc:
        p["description"] = desc
    if kind == "timeseries" and stack:
        p["fieldConfig"]["defaults"]["custom"] = {"stacking": {"mode": "normal"}, "fillOpacity": 30}
    if kind == "logs":
        p["options"] = {"showTime": True, "wrapLogMessage": True, "sortOrder": "Descending"}
        for t in targets:
            t["queryType"] = "range"
    return p


def dashboard(uid, title, panels, variables=()):
    return {"uid": uid, "title": title, "tags": ["quickbite"], "schemaVersion": 39, "version": 1,
            "editable": True, "refresh": "10s", "time": {"from": "now-30m", "to": "now"},
            "timepicker": {}, "templating": {"list": list(variables)}, "annotations": {"list": []},
            "panels": panels}


def app_var():
    return {"name": "application", "label": "Service", "type": "query", "datasource": PROM,
            "query": {"query": 'label_values(jvm_memory_used_bytes, application)', "refId": "v"},
            "refresh": 2, "includeAll": False, "multi": False, "sort": 1,
            "current": {"text": "order-service", "value": "order-service"}}


NOACT = 'uri!~"/actuator.*"'
A = 'application="$application"'

# ---------------------------------------------------------------- 1. service overview (RED + JVM + Hikari)
svc = [
    panel("Requests per second", [(f'sum by (status) (rate(http_server_requests_seconds_count{{{A}, {NOACT}}}[1m]))', "{{status}}")],
          0, 0, unit="reqps", stack=True, desc="Rate: requests per second by HTTP status."),
    panel("Error ratio (5xx)", [f'sum(rate(http_server_requests_seconds_count{{{A}, status=~"5..", {NOACT}}}[5m])) / clamp_min(sum(rate(http_server_requests_seconds_count{{{A}, {NOACT}}}[5m])), 0.001)'],
          8, 0, unit="percentunit", desc="Errors: share of requests that failed with 5xx."),
    panel("Latency p50 / p95 / p99", [
        (f'histogram_quantile(0.50, sum by (le) (rate(http_server_requests_seconds_bucket{{{A}, uri!~"/actuator.*|.*/stream"}}[5m])))', "p50"),
        (f'histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket{{{A}, uri!~"/actuator.*|.*/stream"}}[5m])))', "p95"),
        (f'histogram_quantile(0.99, sum by (le) (rate(http_server_requests_seconds_bucket{{{A}, uri!~"/actuator.*|.*/stream"}}[5m])))', "p99")],
          16, 0, unit="s", desc="Duration. SSE streams are excluded: they stay open for minutes by design."),
    panel("Slowest endpoints (p95)", [(f'topk(8, histogram_quantile(0.95, sum by (uri, le) (rate(http_server_requests_seconds_bucket{{{A}, {NOACT}}}[5m]))))', "{{uri}}")],
          0, 8, w=12, unit="s"),
    panel("Requests per endpoint", [(f'topk(8, sum by (method, uri) (rate(http_server_requests_seconds_count{{{A}, {NOACT}}}[5m])))', "{{method}} {{uri}}")],
          12, 8, w=12, unit="reqps"),
    panel("JVM heap used", [(f'sum by (area) (jvm_memory_used_bytes{{{A}, area="heap"}})', "used"),
                            (f'sum(jvm_memory_max_bytes{{{A}, area="heap"}})', "max")], 0, 16, unit="bytes"),
    panel("GC pause time per second", [(f'sum by (action) (rate(jvm_gc_pause_seconds_sum{{{A}}}[5m]))', "{{action}}")], 8, 16, unit="s"),
    panel("Threads", [(f'jvm_threads_live_threads{{{A}}}', "live"), (f'jvm_threads_daemon_threads{{{A}}}', "daemon")], 16, 16),
    panel("DB connections (Hikari)", [(f'hikaricp_connections_active{{{A}}}', "active"), (f'hikaricp_connections_idle{{{A}}}', "idle"),
                                      (f'hikaricp_connections_pending{{{A}}}', "waiting for a connection"), (f'hikaricp_connections_max{{{A}}}', "max")],
          0, 24, desc="Pending > 0 for long = the pool is too small or queries are slow."),
    panel("Time to get a DB connection (avg)", [f'rate(hikaricp_connections_acquire_seconds_sum{{{A}}}[5m]) / clamp_min(rate(hikaricp_connections_acquire_seconds_count{{{A}}}[5m]), 0.001)'],
          8, 24, unit="s"),
    panel("CPU usage", [(f'process_cpu_usage{{{A}}}', "process"), (f'system_cpu_usage{{{A}}}', "system")], 16, 24, unit="percentunit"),
    panel("Recent logs of this service", [f'{{service_name="$application"}}'], 0, 32, w=24, h=10, kind="logs", ds=LOKI),
]
svc_dash = dashboard("qb-service", "QuickBite / Service overview", svc, [app_var()])

# ---------------------------------------------------------------- 2. business + messaging
OP = 'application="order-service"'
biz = [
    panel("Order outcomes (per 5 min)", [
        (f'sum(increase(outbox_published_total{{{OP}, topic="order.order.confirmed.v1"}}[5m]))', "confirmed"),
        (f'sum(increase(outbox_published_total{{{OP}, topic="order.order.rejected.v1"}}[5m]))', "rejected (no stock)"),
        (f'sum(increase(outbox_published_total{{{OP}, topic="order.order.cancelled.v1"}}[5m]))', "cancelled (payment failed)")],
          0, 0, w=12, desc="The saga result. Counted from the events the order service publishes."),
    panel("Orders created (per 5 min)", [f'sum(increase(outbox_published_total{{{OP}, topic="order.order.created.v1"}}[5m]))'], 12, 0, w=6),
    panel("Order success ratio (15 min)", [
        f'sum(increase(outbox_published_total{{{OP}, topic="order.order.confirmed.v1"}}[15m])) / clamp_min(sum(increase(outbox_published_total{{{OP}, topic=~"order.order.(confirmed|cancelled|rejected).v1"}}[15m])), 1)'],
          18, 0, w=6, unit="percentunit", kind="stat"),
    panel("Events published to Kafka (per second, by topic)", [(f'sum by (topic) (rate(outbox_published_total[1m]))', "{{topic}}")], 0, 8, w=12, unit="ops", stack=True),
    panel("Outbox backlog (events waiting)", [(f'outbox_pending', "{{application}}")], 12, 8, w=6,
          desc="Rows written in the same transaction as the business change and not yet in Kafka. Should hover near 0."),
    panel("Outbox publish failures (5 min)", [(f'sum by (application) (increase(outbox_failures_total[5m]))', "{{application}}")], 18, 8, w=6),
    panel("Dead-letter messages (10 min)", [(f'sum by (application, consumer) (increase(dlq_messages_total[10m]))', "{{application}} / {{consumer}}")], 0, 16, w=8,
          desc="Anything above 0 needs a person."),
    panel("Kafka consumer lag (max records behind)", [(f'max by (application) (kafka_consumer_fetch_manager_records_lag_max)', "{{application}}")], 8, 16, w=8),
    panel("Catalog cache hit ratio", [
        'sum(rate(cache_requests_total{result="hit"}[5m])) / clamp_min(sum(rate(cache_requests_total{result=~"hit|miss"}[5m])), 0.001)'],
          16, 16, w=8, unit="percentunit", desc="hit / (hit + miss). Redis-bypass calls (Redis down) are not counted as misses."),
    panel("Cache requests by result", [(f'sum by (result) (rate(cache_requests_total[5m]))', "{{result}}")], 0, 24, w=8, unit="reqps", stack=True),
    panel("Circuit breaker state (1 = this state)", [(f'resilience4j_circuitbreaker_state == 1', "{{application}} {{name}}: {{state}}")], 8, 24, w=8,
          desc="closed = normal, open = rejecting calls, half_open = probing."),
    panel("Calls through breakers (by result)", [(f'sum by (name, kind) (rate(resilience4j_circuitbreaker_calls_seconds_count[5m]))', "{{name}} {{kind}}")], 16, 24, w=8, unit="ops"),
    panel("Gateway: rate-limit rejections per second", [(f'sum by (scope) (rate(ratelimit_rejected_total[1m]))', "{{scope}}")], 0, 32, w=12, unit="reqps",
          desc="scope auth = login/register brute-force limiter, user = per logged-in user, ip = anonymous."),
    panel("Gateway: 429 / 503 responses", [(f'sum by (status) (rate(http_server_requests_seconds_count{{application="api-gateway", status=~"429|503"}}[1m]))', "{{status}}")], 12, 32, w=12, unit="reqps"),
    panel("Errors in the logs (all services)", ['{service_name=~".+", level="ERROR"}'], 0, 40, w=24, h=10, kind="logs", ds=LOKI),
]
biz_dash = dashboard("qb-business", "QuickBite / Orders and messaging", biz)

# ---------------------------------------------------------------- 3. trace one order through the logs
CID = {"name": "correlationId", "label": "Correlation id", "type": "textbox", "query": "", "current": {"text": "", "value": ""}}
trace = [
    panel("All services, one correlation id", ['{service_name=~".+"} | json | correlationId="$correlationId"'], 0, 0, w=24, h=16, kind="logs", ds=LOKI,
          desc="Paste the X-Correlation-Id header of a request (browser dev tools, or the response of curl -i)."),
    panel("Log volume by service", [(f'sum by (service_name) (count_over_time({{service_name=~".+"}}[1m]))', "{{service_name}}")], 0, 16, w=12, ds=LOKI, stack=True),
    panel("Log volume by level", [(f'sum by (level) (count_over_time({{service_name=~".+"}}[1m]))', "{{level}}")], 12, 16, w=12, ds=LOKI, stack=True),
]
trace_dash = dashboard("qb-logs", "QuickBite / Follow one request in the logs", trace, [CID])

OUT.mkdir(parents=True, exist_ok=True)
for d in (svc_dash, biz_dash, trace_dash):
    (OUT / f"{d['uid']}.json").write_text(json.dumps(d, indent=2) + "\n")
    print("wrote", d["uid"], len(d["panels"]), "panels")
