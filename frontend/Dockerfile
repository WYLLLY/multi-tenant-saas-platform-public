FROM node:24.22.1-alpine@sha256:06d7adf3e0ef61a13f1d28682726366f97a15aa1888c934d3ecec86c33918b53 AS build
WORKDIR /build
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-fund
COPY frontend/ ./
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.30-alpine@sha256:f5116ed4606f3eb015dd4a8e28cb9b351476dc0ad4bc6e9f93b19cec130cdf03
USER root
# Use the base image's NGINX signing key to keep the runtime and dynamic modules ABI-aligned.
RUN apk add --no-cache --upgrade \
    --repository https://nginx.org/packages/alpine/v3.24/main \
    musl=1.2.6-r3 musl-utils=1.2.6-r3 brotli-libs=1.2.1-r0 \
    curl=8.23.0-r0 libcurl=8.23.0-r0 libexpat=2.11.0-r0 libxslt=1.1.43-r4 \
    busybox=1.37.0-r32 busybox-binsh=1.37.0-r32 ssl_client=1.37.0-r32 \
    nginx=1.30.8-r1 nginx-module-geoip=1.30.8-r1 nginx-module-image-filter=1.30.8-r1 \
    nginx-module-njs=1.30.8.1.0.2-r1 nginx-module-xslt=1.30.8-r1
COPY frontend/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/dist /usr/share/nginx/html
COPY docs/openapi.json /usr/share/nginx/html/openapi.json
USER 101:101
EXPOSE 8080
