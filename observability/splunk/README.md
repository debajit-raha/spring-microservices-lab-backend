# Splunk for the Spring Microservices Lab

## Honest status

This repository does NOT currently use Splunk. There is no Splunk container, no
logging driver, and no forwarder in the default setup. Observability today is:

- Spring Boot Actuator health/metrics endpoints (/actuator/health, /actuator/prometheus).
- The X-Correlation-ID header propagated across services by FeignConfig.
- `docker compose logs` or `kubectl logs` for raw container output.

Everything below is an OPTIONAL add-on. It is provided as real, runnable files so
you can enable it when you need centralised logs.

## Why (and when) to use Splunk

Use it once a single request spans several services (gateway -> order -> user) and
you can no longer correlate failures by reading one container at a time. Splunk
gives you centralised search, correlation by correlation ID, alerting, and
dashboards. If you only run one service, plain `docker logs` is enough and Splunk
is overkill.

## Files in this folder

| File | Purpose |
|------|---------|
| docker-compose.splunk.yml | Compose overlay: runs Splunk and sends every service log to it via the docker splunk logging driver |
| fluent-bit-kind.yaml | Kubernetes DaemonSet that ships all pod logs to Splunk HEC (for kind or any cluster) |
| README.md | This guide |

## Part A - Docker Compose setup (local / AWS EC2 / Oracle VM)

### A1. Start Splunk and the stack

From the repo root:

~~~bash
export DB_PASSWORD=smoketest123
export DB_USER=postgres
export SPLUNK_PASSWORD=Changeme123
export SPLUNK_HEC_TOKEN=11111111-1111-1111-1111-111111111111
docker compose -f docker-compose.aws.yml -f observability/splunk/docker-compose.splunk.yml up -d --build
~~~

The splunk/splunk image auto-enables the HTTP Event Collector (HEC) because
SPLUNK_HEC_TOKEN is set. The docker splunk logging driver on each service posts
its stdout to http://splunk:8088 using that token.

### A2. Wait for Splunk to be ready

Splunk first boot takes 1-3 minutes. Watch it:

~~~bash
docker logs -f splunk
~~~

Wait until the web UI responds:

~~~bash
until curl -sf http://localhost:8000 >/dev/null; do echo waiting; sleep 5; done; echo SPLUNK_UP
~~~

### A3. Verify logs are arriving via HEC

Send a test event directly to HEC:

~~~bash
curl -k http://localhost:8088/services/collector/event \
  -H "Authorization: Splunk ${SPLUNK_HEC_TOKEN}" \
  -d '{"event":"hec-smoke-test","sourcetype":"manual"}'
~~~

Expected JSON reply contains code 0. Then open the Splunk web UI at
http://localhost:8000 (admin / your SPLUNK_PASSWORD) and run a search:

~~~
index=main hec-smoke-test
index=main user-service
index=main "FATAL: database"
~~~

### A4. Stop

~~~bash
docker compose -f docker-compose.aws.yml -f observability/splunk/docker-compose.splunk.yml down
~~~

## Part B - Kubernetes / kind setup

Kind pods log to the node filesystem, not to Docker, so the docker logging driver
does not apply. Use the Fluent Bit DaemonSet instead.

### B1. Run a reachable Splunk

The simplest path: run Splunk with the Part A overlay on the host, then expose it
to the kind node. Find the kind network gateway:

~~~bash
docker network inspect kind -f '{{(index .IPAM.Config 0).Gateway}}'
~~~

Assume it prints 172.18.0.1. Use that as the HEC host.

### B2. Create the HEC token secret

~~~bash
kubectl create secret generic splunk-hec -n microservices \
  --from-literal=token=${SPLUNK_HEC_TOKEN}
~~~

### B3. Point Fluent Bit at your Splunk host

Edit observability/splunk/fluent-bit-kind.yaml and set SPLUNK_HEC_HOST to the
gateway IP from B1 (default placeholder is splunk.local). Then apply:

~~~bash
kubectl apply -f observability/splunk/fluent-bit-kind.yaml
~~~

### B4. Verify

~~~bash
kubectl get pods -n microservices -l app=fluent-bit
kubectl logs -n microservices -l app=fluent-bit --tail=20
~~~

Then in the Splunk UI search:

~~~
index=main kube.user-service
index=main gateway-service
~~~

## Part C - What to change in the application (optional)

No Java change is required for Parts A and B: the docker logging driver and
Fluent Bit read stdout. If you want structured fields (service name, level,
correlation ID as searchable fields) you can add a Logstash-Logback encoder and an
HTTP appender to HEC. That is optional and not required to get centralised search.

The X-Correlation-ID is already propagated by FeignConfig, so searching that value
in Splunk already shows the cross-service path for a request.

## Free / low-cost alternatives

If Splunk licensing is a concern, the same pattern works with: Splunk Free (limited
daily ingest), Splunk Observability free trial, ELK or OpenSearch, Grafana Loki
with Grafana, or Graylog.

## Caveats (be honest with students)

- With the docker splunk driver, `docker logs <service>` stops showing that
  service's output; logs go to Splunk instead.
- The splunk/splunk image is large (multi-GB) and slow to start; do not expect it
  to be ready in seconds.
- HEC over http is fine for local dev; use https with a valid cert in production.
- This add-on is optional. The core lab (build, tests, compose, kind, cloud deploy)
  does not depend on Splunk and was verified without it.
