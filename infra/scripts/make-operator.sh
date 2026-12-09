#!/bin/sh
# Promotes an existing account to platform operator. Only a database administrator can do this:
# the application's own database role has no privilege on that column.
# Usage: infra/scripts/make-operator.sh you@company.com
set -e
email="$1"
[ -n "$email" ] || { echo "usage: $0 email"; exit 1; }

here="$(cd "$(dirname "$0")" && pwd)"
set -a; . "$here/../.env"; set +a

echo "update identity.users set platform_operator = true where lower(email) = lower(:'email') returning email;" |
  docker compose -f "$here/../docker-compose.yml" --env-file "$here/../.env" exec -T postgres \
    psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1 -v email="$email"