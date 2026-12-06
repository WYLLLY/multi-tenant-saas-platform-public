#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
if [ -e .local/tls/certificate.pem ]; then
  printf '%s\n' 'Disposable TLS fixtures already exist.'
  exit 0
fi
umask 077
mkdir -p .local/tls
chmod 700 .local .local/tls
openssl req -x509 -newkey rsa:2048 -nodes -days 7 -keyout .local/tls/ca.key -out .local/tls/ca.pem -subj '/CN=Project4 Disposable Test CA' >/dev/null 2>&1
openssl req -newkey rsa:2048 -nodes -keyout .local/tls/private.key -out .local/tls/server.csr -subj '/CN=localhost' >/dev/null 2>&1
cat > .local/tls/extensions <<'EXT'
subjectAltName=DNS:localhost,DNS:frontend,IP:127.0.0.1
extendedKeyUsage=serverAuth
basicConstraints=CA:FALSE
EXT
openssl x509 -req -in .local/tls/server.csr -CA .local/tls/ca.pem -CAkey .local/tls/ca.key -CAserial .local/tls/ca.srl -CAcreateserial -out .local/tls/certificate.pem -days 7 -extfile .local/tls/extensions >/dev/null 2>&1
# Parent stays0700; individual file mounts permit the non-root nginx runtime to read.
chmod 644 .local/tls/private.key .local/tls/certificate.pem .local/tls/ca.pem
rm -f .local/tls/server.csr .local/tls/extensions .local/tls/ca.srl
printf '%s\n' 'Generated disposable TLS fixtures; CA key is never mounted into the application.'
