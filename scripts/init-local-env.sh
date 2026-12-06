#!/bin/sh
set -eu
umask 077
if [ ! -e .env ]; then
    (set -C; : > .env) || exit 1
fi
for key in POSTGRES_PASSWORD APP_WEB_PASSWORD APP_MIGRATOR_PASSWORD APP_MAILER_PASSWORD AUTH_RATE_LIMIT_KEY EMAIL_ENCRYPTION_KEY; do
    if ! grep -q "^${key}=" .env; then
        printf '%s=%s\n' "$key" "$(openssl rand -hex 32)" >> .env
    fi
done
chmod 600 .env
printf '%s\n' 'Local .env is ready; existing credentials preserved (mode 600).'
