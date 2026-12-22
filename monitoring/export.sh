#!/usr/bin/env bash
# Saves what Prometheus kept of a run, for charts: requests a second to the proxy, and CPU and memory
# of every container, once a second. Needs curl and jq, and monitoring on during the run.
#
#   monitoring/export.sh [results/results.json] [results/series.json]
set -euo pipefail

results=${1:-results/results.json}
out=${2:-results/series.json}
from=$(jq -r '.stages[0].from' "$results")
to=$(jq -r '.stages[-1].to' "$results")

series() {
  curl --silent --show-error --fail --get http://localhost:9090/api/v1/query_range \
    --data-urlencode "query=$1" --data-urlencode "start=$from" --data-urlencode "end=$to" --data-urlencode step=1 |
    jq '[.data.result[] | {name: (.metric.service // .metric.method), values: [.values[] | [.[0], (.[1] | tonumber)]]}]'
}

jq -n --arg from "$from" --arg to "$to" \
  --argjson requests "$(series 'sum by (method) (rate(axon_postgres_proxy_rpc_server_calls_total{method=~"Source|Append"}[5s]))')" \
  --argjson cores "$(series 'rate(container_cpu_usage_nanoseconds_total[10s]) / 1e9')" \
  --argjson bytes "$(series 'container_memory_usage_total_bytes')" \
  '{from: $from, to: $to, requestsPerSecond: $requests, cpuCores: $cores, memoryBytes: $bytes}' >"$out"
echo "$out"
