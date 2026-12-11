#!/usr/bin/env sh
set -eu

# We take instanceID from IMDS if possible
IID=""
TOK="$(curl -sS -m 0.5 -X PUT http://169.254.169.254/latest/api/token \
  -H 'X-aws-ec2-metadata-token-ttl-seconds: 21600' || true)"
if [ -n "$TOK" ]; then
  IID="$(curl -sS -m 0.5 -H "X-aws-ec2-metadata-token: $TOK" \
    http://169.254.169.254/latest/meta-data/instance-id || true)"
else
  IID="$(curl -sS -m 0.5 http://169.254.169.254/latest/meta-data/instance-id || true)"
fi

if [ -n "$IID" ]; then
  export NEW_RELIC_PROCESS_HOST_DISPLAY_NAME="$IID"
  export HOST_INSTANCE_ID="$IID"
fi

# Enable New Relic Java agent and set Micronaut environment only in production
if [ "${ENVIRONMENT:-}" = "prod" ]; then
  export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:+$JAVA_TOOL_OPTIONS }-javaagent:/newrelic/newrelic.jar"
  export JAVA_OPTS="${JAVA_OPTS:+$JAVA_OPTS }-Dmicronaut.environments=prod"
fi

exec java ${JAVA_OPTS:-} -jar /app/app.jar
