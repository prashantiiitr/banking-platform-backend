#!/bin/sh
set -eu
./mvnw -B -ntp verify
 docker compose config --quiet
