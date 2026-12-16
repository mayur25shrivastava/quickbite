#!/usr/bin/env bash
# Shows what is in the dead-letter topics (messages that failed all retries or could not be parsed).
#
#   ./scripts/dlq-inspect.sh               # list all *.dlq topics with their message counts
#   ./scripts/dlq-inspect.sh <topic.dlq>   # print the messages of one dead-letter topic
#
# Runs the Kafka command-line tools inside the compose "kafka" container (start it with: docker compose up -d kafka).
# The original topic, key, payload and the exception are in the message headers (--property print.headers=true).

set -eu

KAFKA="docker compose exec -T kafka"
TOOLS=/opt/kafka/bin
BOOTSTRAP=localhost:9092

if [ $# -eq 0 ]; then
  echo "Dead-letter topics and their message counts:"
  for topic in $($KAFKA $TOOLS/kafka-topics.sh --bootstrap-server $BOOTSTRAP --list | tr -d '\r' | grep '\.dlq$' || true); do
    count="$($KAFKA $TOOLS/kafka-get-offsets.sh --bootstrap-server $BOOTSTRAP --topic "$topic" 2>/dev/null \
      | tr -d '\r' | awk -F: '{sum += $3} END {print sum + 0}')"
    echo "  $topic  $count"
  done
  echo
  echo "Print one with: $0 <topic>"
  exit 0
fi

$KAFKA $TOOLS/kafka-console-consumer.sh --bootstrap-server $BOOTSTRAP --topic "$1" --from-beginning \
  --timeout-ms 5000 --property print.key=true --property print.headers=true
