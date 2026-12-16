#!/usr/bin/env python3
"""Writes the Kubernetes manifests in deploy/k8s/base/ (one file per service).

Why a generator: nine Spring Boot services share the same Deployment shape (probes, security context, env wiring).
Writing it once avoids nine copies drifting apart. The OUTPUT is plain YAML that is committed, so nobody needs this
script to read or apply the manifests. Re-run it after changing a service's settings:

    python3 scripts/gen_k8s.py

The environment variables of each service mirror docker-compose.yml. Keep the two in step.
"""
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "deploy" / "k8s" / "base"

LABELS = "app.kubernetes.io/part-of: quickbite"

# Non-secret settings: one ConfigMap, each service picks the keys it needs.
CONFIG = {
    "POSTGRES_USER": "quickbite",
    "JWT_ISSUER": "quickbite-auth",
    "KAFKA_BOOTSTRAP_SERVERS": "kafka:9092",
    "REDIS_HOST": "redis",
    "SAGA_MODE": "choreography",          # the SAME value must reach order, catalog and payment service
    "SAGA_STEP_TIMEOUT": "PT60S",
    "TRACKING_SIMULATOR_ENABLED": "true",
    "RATE_LIMIT_ENABLED": "true",
    "CORS_ALLOWED_ORIGINS": "http://localhost:5173",
    "AI_PROVIDER": "mock",
    "AI_EMBEDDING_PROVIDER": "",
    "OLLAMA_BASE_URL": "http://ollama:11434",
    # No tracing backend in this base: sample nothing instead of logging export errors.
    "TRACING_SAMPLING_PROBABILITY": "0",
    "OTLP_TRACING_ENDPOINT": "http://otel-collector:4318/v1/traces",
}

# name, port, extra literal env, config keys, secret keys, optional secret keys, things to wait for
SERVICES = [
    dict(name="auth-service", port=8081, literal={"AUTH_DB_URL": "jdbc:postgresql://postgres:5432/auth_db"},
         config=["POSTGRES_USER", "JWT_ISSUER"], secret=["POSTGRES_PASSWORD", "JWT_SECRET"],
         optional=["ADMIN_EMAIL", "ADMIN_PASSWORD"], wait=["postgres:5432"]),
    dict(name="catalog-service", port=8082, literal={"CATALOG_DB_URL": "jdbc:postgresql://postgres:5432/catalog_db"},
         config=["POSTGRES_USER", "JWT_ISSUER", "SAGA_MODE", "REDIS_HOST", "KAFKA_BOOTSTRAP_SERVERS"],
         secret=["POSTGRES_PASSWORD", "JWT_SECRET", "INTERNAL_API_KEY"], optional=[],
         wait=["postgres:5432", "redis:6379", "kafka:9092"], hpa=True),
    dict(name="order-service", port=8083,
         literal={"ORDERS_DB_URL": "jdbc:postgresql://postgres:5432/orders_db",
                  "CATALOG_SERVICE_URL": "http://catalog-service:8082"},
         config=["POSTGRES_USER", "JWT_ISSUER", "SAGA_MODE", "SAGA_STEP_TIMEOUT", "KAFKA_BOOTSTRAP_SERVERS"],
         secret=["POSTGRES_PASSWORD", "JWT_SECRET", "INTERNAL_API_KEY"], optional=[],
         wait=["postgres:5432", "kafka:9092"], hpa=True),
    dict(name="payment-service", port=8084, literal={"PAYMENT_DB_URL": "jdbc:postgresql://postgres:5432/payment_db"},
         config=["POSTGRES_USER", "SAGA_MODE", "KAFKA_BOOTSTRAP_SERVERS"], secret=["POSTGRES_PASSWORD"], optional=[],
         wait=["postgres:5432", "kafka:9092"]),
    dict(name="delivery-service", port=8085, literal={"DELIVERY_DB_URL": "jdbc:postgresql://postgres:5432/delivery_db"},
         config=["POSTGRES_USER", "JWT_ISSUER", "KAFKA_BOOTSTRAP_SERVERS", "TRACKING_SIMULATOR_ENABLED"],
         secret=["POSTGRES_PASSWORD", "JWT_SECRET"], optional=[], wait=["postgres:5432", "kafka:9092"]),
    dict(name="notification-service", port=8086,
         literal={"NOTIFICATION_DB_URL": "jdbc:postgresql://postgres:5432/notification_db"},
         config=["POSTGRES_USER", "JWT_ISSUER", "KAFKA_BOOTSTRAP_SERVERS"], secret=["POSTGRES_PASSWORD", "JWT_SECRET"],
         optional=[], wait=["postgres:5432", "kafka:9092"]),
    dict(name="ai-service", port=8087,
         literal={"AI_DB_URL": "jdbc:postgresql://postgres:5432/ai_db", "ORDER_SERVICE_URL": "http://order-service:8083"},
         config=["POSTGRES_USER", "JWT_ISSUER", "KAFKA_BOOTSTRAP_SERVERS", "REDIS_HOST", "AI_PROVIDER",
                 "AI_EMBEDDING_PROVIDER", "OLLAMA_BASE_URL"],
         secret=["POSTGRES_PASSWORD", "JWT_SECRET"], optional=["OPENAI_API_KEY", "ANTHROPIC_API_KEY"],
         wait=["postgres:5432", "redis:6379", "kafka:9092"], hpa=True, memory="1Gi"),
    dict(name="search-service", port=8088, literal={"SEARCH_DB_URL": "jdbc:postgresql://postgres:5432/search_db"},
         config=["POSTGRES_USER", "JWT_ISSUER", "KAFKA_BOOTSTRAP_SERVERS"], secret=["POSTGRES_PASSWORD", "JWT_SECRET"],
         optional=[], wait=["postgres:5432", "kafka:9092"]),
    dict(name="api-gateway", port=8080,
         literal={"AUTH_SERVICE_URL": "http://auth-service:8081", "CATALOG_SERVICE_URL": "http://catalog-service:8082",
                  "ORDER_SERVICE_URL": "http://order-service:8083", "DELIVERY_SERVICE_URL": "http://delivery-service:8085",
                  "NOTIFICATION_SERVICE_URL": "http://notification-service:8086",
                  "AI_SERVICE_URL": "http://ai-service:8087", "SEARCH_SERVICE_URL": "http://search-service:8088"},
         config=["JWT_ISSUER", "REDIS_HOST", "RATE_LIMIT_ENABLED", "CORS_ALLOWED_ORIGINS"], secret=["JWT_SECRET"],
         optional=[], wait=["redis:6379"], hpa=True),
]

TRACING = ["TRACING_SAMPLING_PROBABILITY", "OTLP_TRACING_ENDPOINT"]


def q(value: str) -> str:
    return '"' + value.replace('"', '\\"') + '"'


def env_block(svc) -> str:
    lines = ["            - { name: SPRING_PROFILES_ACTIVE, value: docker }"]
    for key, value in svc["literal"].items():
        lines.append(f"            - {{ name: {key}, value: {q(value)} }}")
    for key in svc["config"] + TRACING:
        lines.append(f"            - name: {key}\n              valueFrom: {{ configMapKeyRef: {{ name: quickbite-config, key: {key} }} }}")
    for key in svc["secret"]:
        lines.append(f"            - name: {key}\n              valueFrom: {{ secretKeyRef: {{ name: quickbite-secrets, key: {key} }} }}")
    for key in svc["optional"]:
        lines.append(f"            - name: {key}\n              valueFrom: {{ secretKeyRef: {{ name: quickbite-secrets, key: {key}, optional: true }} }}")
    return "\n".join(lines)


def waits(svc) -> str:
    # One tiny init container per dependency would be noisy: one loop over all of them.
    targets = " ".join(svc["wait"])
    script = f"for t in {targets}; do h=${{t%:*}}; p=${{t#*:}}; until nc -z $h $p; do echo waiting for $t; sleep 2; done; done"
    return f"""      initContainers:
        - name: wait-for-dependencies
          image: busybox:1.36
          command: ["sh", "-c", {q(script)}]
          securityContext: {{ allowPrivilegeEscalation: false, readOnlyRootFilesystem: true, runAsNonRoot: true, runAsUser: 10001, capabilities: {{ drop: [ALL] }} }}
          resources: {{ requests: {{ cpu: 5m, memory: 8Mi }}, limits: {{ memory: 32Mi }} }}"""


def deployment(svc) -> str:
    name, port = svc["name"], svc["port"]
    memory = svc.get("memory", "768Mi")
    # No replicas line when an HPA owns the count (kubectl apply would otherwise reset it to 1 at every deploy).
    replicas = "" if svc.get("hpa") else "  replicas: 1\n"
    return f"""apiVersion: apps/v1
kind: Deployment
metadata:
  name: {name}
  labels:
    app.kubernetes.io/name: {name}
    {LABELS}
    quickbite/runtime: jvm      # lets an overlay patch all Spring Boot services at once
spec:
{replicas}  selector:
    matchLabels:
      app.kubernetes.io/name: {name}
  template:
    metadata:
      labels:
        app.kubernetes.io/name: {name}
        {LABELS}
    spec:
      # Kubernetes injects KAFKA_PORT=tcp://... style variables for every Service; that breaks some images. Not needed: DNS is used.
      enableServiceLinks: false
      automountServiceAccountToken: false     # the services never call the Kubernetes API: no token inside the pod
      securityContext:
        runAsNonRoot: true
        runAsUser: 10001      # numeric on purpose: Kubernetes cannot check that the image's named user (appuser) is not root
        runAsGroup: 10001
        seccompProfile: {{ type: RuntimeDefault }}
{waits(svc)}
      containers:
        - name: {name}
          image: quickbite/{name}
          imagePullPolicy: IfNotPresent
          ports:
            - {{ name: http, containerPort: {port} }}
          env:
{env_block(svc)}
          # Memory: the JVM takes 75% of the limit as heap (-XX:MaxRAMPercentage=75 in the Dockerfile).
          # No CPU limit on purpose: a limit throttles the JVM during start-up and under bursts.
          resources:
            requests: {{ cpu: 250m, memory: 384Mi }}
            limits: {{ memory: {memory} }}
          startupProbe:
            httpGet: {{ path: /actuator/health/readiness, port: http }}
            periodSeconds: 5
            failureThreshold: 48        # up to 4 minutes for Flyway migrations and Kafka consumers on a small machine
          readinessProbe:
            httpGet: {{ path: /actuator/health/readiness, port: http }}
            periodSeconds: 5
            failureThreshold: 3
          livenessProbe:
            httpGet: {{ path: /actuator/health/liveness, port: http }}
            periodSeconds: 10
            failureThreshold: 3
          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            capabilities: {{ drop: [ALL] }}
          volumeMounts:
            - {{ name: tmp, mountPath: /tmp }}
      volumes:
        - name: tmp
          emptyDir: {{}}
---
apiVersion: v1
kind: Service
metadata:
  name: {name}
  labels:
    app.kubernetes.io/name: {name}
    {LABELS}
spec:
  selector:
    app.kubernetes.io/name: {name}
  ports:
    - {{ name: http, port: {port}, targetPort: http }}
"""


def hpa(svc) -> str:
    return f"""apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata:
  name: {svc['name']}
  labels:
    {LABELS}
spec:
  scaleTargetRef: {{ apiVersion: apps/v1, kind: Deployment, name: {svc['name']} }}
  minReplicas: 1
  maxReplicas: 3
  metrics:
    - type: Resource
      resource:
        name: cpu
        target: {{ type: Utilization, averageUtilization: 70 }}   # of the 250m request
  behavior:
    scaleDown:
      stabilizationWindowSeconds: 120
"""


def frontend() -> str:
    return f"""apiVersion: apps/v1
kind: Deployment
metadata:
  name: frontend
  labels:
    app.kubernetes.io/name: frontend
    {LABELS}
spec:
  replicas: 1
  selector:
    matchLabels:
      app.kubernetes.io/name: frontend
  template:
    metadata:
      labels:
        app.kubernetes.io/name: frontend
        {LABELS}
    spec:
      enableServiceLinks: false
      automountServiceAccountToken: false
      containers:
        - name: frontend
          image: quickbite/frontend      # the API address is baked in at build time (VITE_API_URL), see the README
          imagePullPolicy: IfNotPresent
          ports:
            - {{ name: http, containerPort: 80 }}
          resources:
            requests: {{ cpu: 10m, memory: 16Mi }}
            limits: {{ memory: 64Mi }}
          readinessProbe:
            httpGet: {{ path: /, port: http }}
            periodSeconds: 5
          livenessProbe:
            httpGet: {{ path: /, port: http }}
            periodSeconds: 20
---
apiVersion: v1
kind: Service
metadata:
  name: frontend
  labels:
    app.kubernetes.io/name: frontend
    {LABELS}
spec:
  selector:
    app.kubernetes.io/name: frontend
  ports:
    - {{ name: http, port: 80, targetPort: http }}
"""


def redis() -> str:
    return f"""# Cache, rate-limit counters and the AI chat cache. All of it can be lost without harm, so no volume.
apiVersion: apps/v1
kind: Deployment
metadata:
  name: redis
  labels:
    app.kubernetes.io/name: redis
    {LABELS}
spec:
  replicas: 1
  selector:
    matchLabels:
      app.kubernetes.io/name: redis
  template:
    metadata:
      labels:
        app.kubernetes.io/name: redis
        {LABELS}
    spec:
      enableServiceLinks: false
      containers:
        - name: redis
          image: redis:7-alpine
          ports:
            - {{ name: redis, containerPort: 6379 }}
          resources:
            requests: {{ cpu: 50m, memory: 64Mi }}
            limits: {{ memory: 256Mi }}
          readinessProbe:
            exec: {{ command: [redis-cli, ping] }}
            periodSeconds: 5
          livenessProbe:
            exec: {{ command: [redis-cli, ping] }}
            periodSeconds: 10
---
apiVersion: v1
kind: Service
metadata:
  name: redis
  labels:
    app.kubernetes.io/name: redis
    {LABELS}
spec:
  selector:
    app.kubernetes.io/name: redis
  ports:
    - {{ name: redis, port: 6379, targetPort: redis }}
"""


def postgres() -> str:
    script = (ROOT / "infra" / "postgres" / "init-databases.sh").read_text().rstrip("\n")
    indented = "\n".join(("    " + line) if line else "" for line in script.split("\n"))
    return f"""# One PostgreSQL server with one database per service (the script is the same one docker-compose uses).
# A single replica with a volume is fine for a demo. In production use a managed database or an operator
# (CloudNativePG, Zalando): replication, backups and failover are not something to hand-roll in a StatefulSet.
apiVersion: v1
kind: ConfigMap
metadata:
  name: postgres-init
  labels:
    {LABELS}
data:
  init-databases.sh: |
{indented}
---
apiVersion: apps/v1
kind: StatefulSet
metadata:
  name: postgres
  labels:
    app.kubernetes.io/name: postgres
    {LABELS}
spec:
  serviceName: postgres
  replicas: 1
  selector:
    matchLabels:
      app.kubernetes.io/name: postgres
  template:
    metadata:
      labels:
        app.kubernetes.io/name: postgres
        {LABELS}
    spec:
      enableServiceLinks: false
      containers:
        - name: postgres
          image: pgvector/pgvector:pg16
          ports:
            - {{ name: postgres, containerPort: 5432 }}
          env:
            - name: POSTGRES_USER
              valueFrom: {{ configMapKeyRef: {{ name: quickbite-config, key: POSTGRES_USER }} }}
            - name: POSTGRES_PASSWORD
              valueFrom: {{ secretKeyRef: {{ name: quickbite-secrets, key: POSTGRES_PASSWORD }} }}
            - name: PGDATA
              value: /var/lib/postgresql/data/pgdata     # a sub-directory: the volume root contains lost+found, initdb refuses that
          resources:
            requests: {{ cpu: 100m, memory: 256Mi }}
            limits: {{ memory: 1Gi }}
          readinessProbe:
            exec: {{ command: [sh, -c, 'pg_isready -U "$POSTGRES_USER" -d postgres'] }}
            periodSeconds: 5
          livenessProbe:
            exec: {{ command: [sh, -c, 'pg_isready -U "$POSTGRES_USER" -d postgres'] }}
            periodSeconds: 10
            failureThreshold: 6
          volumeMounts:
            - {{ name: data, mountPath: /var/lib/postgresql/data }}
            - {{ name: init, mountPath: /docker-entrypoint-initdb.d, readOnly: true }}
      volumes:
        - name: init
          configMap: {{ name: postgres-init }}
  volumeClaimTemplates:
    - metadata:
        name: data
      spec:
        accessModes: [ReadWriteOnce]
        resources:
          requests: {{ storage: 5Gi }}
---
apiVersion: v1
kind: Service
metadata:
  name: postgres
  labels:
    app.kubernetes.io/name: postgres
    {LABELS}
spec:
  selector:
    app.kubernetes.io/name: postgres
  ports:
    - {{ name: postgres, port: 5432, targetPort: postgres }}
"""


def kafka() -> str:
    return f"""# Single-node Kafka in KRaft mode (no ZooKeeper). Replication factor 1: a demo setup, NOT highly available.
# In production use three brokers (an operator such as Strimzi) or a managed service, and raise the replication factors.
apiVersion: apps/v1
kind: StatefulSet
metadata:
  name: kafka
  labels:
    app.kubernetes.io/name: kafka
    {LABELS}
spec:
  serviceName: kafka
  replicas: 1
  selector:
    matchLabels:
      app.kubernetes.io/name: kafka
  template:
    metadata:
      labels:
        app.kubernetes.io/name: kafka
        {LABELS}
    spec:
      enableServiceLinks: false          # a Service called "kafka" would otherwise inject KAFKA_PORT and confuse the image
      securityContext:
        fsGroup: 1000                    # the image runs as uid 1000 and must be able to write the volume
      containers:
        - name: kafka
          image: apache/kafka:3.8.1
          ports:
            - {{ name: broker, containerPort: 9092 }}
            - {{ name: controller, containerPort: 9093 }}
          env:
            - {{ name: KAFKA_NODE_ID, value: "1" }}
            - {{ name: KAFKA_PROCESS_ROLES, value: "broker,controller" }}
            - {{ name: KAFKA_LISTENERS, value: "PLAINTEXT://:9092,CONTROLLER://:9093" }}
            - {{ name: KAFKA_ADVERTISED_LISTENERS, value: "PLAINTEXT://kafka:9092" }}
            - {{ name: KAFKA_LISTENER_SECURITY_PROTOCOL_MAP, value: "CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT" }}
            - {{ name: KAFKA_CONTROLLER_LISTENER_NAMES, value: CONTROLLER }}
            - {{ name: KAFKA_CONTROLLER_QUORUM_VOTERS, value: "1@kafka:9093" }}
            - {{ name: KAFKA_INTER_BROKER_LISTENER_NAME, value: PLAINTEXT }}
            - {{ name: KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR, value: "1" }}
            - {{ name: KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR, value: "1" }}
            - {{ name: KAFKA_TRANSACTION_STATE_LOG_MIN_ISR, value: "1" }}
            - {{ name: KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS, value: "0" }}
            - {{ name: KAFKA_LOG_DIRS, value: /var/lib/kafka/data/logs }}
          resources:
            requests: {{ cpu: 200m, memory: 512Mi }}
            limits: {{ memory: 1Gi }}
          startupProbe:
            tcpSocket: {{ port: broker }}
            periodSeconds: 5
            failureThreshold: 36
          readinessProbe:
            tcpSocket: {{ port: broker }}
            periodSeconds: 5
          livenessProbe:
            tcpSocket: {{ port: broker }}
            periodSeconds: 10
            failureThreshold: 6
          volumeMounts:
            - {{ name: data, mountPath: /var/lib/kafka/data }}
  volumeClaimTemplates:
    - metadata:
        name: data
      spec:
        accessModes: [ReadWriteOnce]
        resources:
          requests: {{ storage: 5Gi }}
---
# Headless on purpose, and it publishes addresses before the pod is ready: the broker has to resolve its OWN name
# ("kafka", used in the advertised listener and the controller quorum) while it is still starting.
apiVersion: v1
kind: Service
metadata:
  name: kafka
  labels:
    app.kubernetes.io/name: kafka
    {LABELS}
spec:
  clusterIP: None
  publishNotReadyAddresses: true
  selector:
    app.kubernetes.io/name: kafka
  ports:
    - {{ name: broker, port: 9092, targetPort: broker }}
    - {{ name: controller, port: 9093, targetPort: controller }}
"""


def namespace() -> str:
    return f"""apiVersion: v1
kind: Namespace
metadata:
  name: quickbite
  labels:
    {LABELS}
"""


def configmap() -> str:
    rows = "\n".join(f"  {k}: {q(v)}" for k, v in CONFIG.items())
    return f"""# Non-secret settings. Secrets (passwords, JWT secret, API keys) live in the Secret "quickbite-secrets",
# which is NOT in this repository: see deploy/k8s/README.md and secrets.env.example.
apiVersion: v1
kind: ConfigMap
metadata:
  name: quickbite-config
  labels:
    {LABELS}
data:
{rows}
"""


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob("*.yaml"):
        old.unlink()
    files = {
        "namespace.yaml": namespace(), "config.yaml": configmap(), "postgres.yaml": postgres(),
        "redis.yaml": redis(), "kafka.yaml": kafka(), "frontend.yaml": frontend(),
    }
    hpas = []
    for svc in SERVICES:
        files[f"{svc['name']}.yaml"] = deployment(svc)
        if svc.get("hpa"):
            hpas.append(hpa(svc))
    files["autoscaling.yaml"] = "---\n".join(hpas)
    for name, text in files.items():
        (OUT / name).write_text(text)
    resources = "\n".join(f"  - {name}" for name in sorted(files))
    (OUT / "kustomization.yaml").write_text(
        f"apiVersion: kustomize.config.k8s.io/v1beta1\nkind: Kustomization\nnamespace: quickbite\nresources:\n{resources}\n"
    )
    print(f"wrote {len(files) + 1} files to {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
