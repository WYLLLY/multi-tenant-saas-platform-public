FROM maven:3.9.11-eclipse-temurin-21@sha256:6fdc855a6ed81d288ca7ca37ac6ff5e9308b612485c0801d70b25a858c83d237 AS maven-base

FROM maven-base AS build
WORKDIR /build
COPY backend/pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY backend/src ./src
RUN mvn -B -ntp -DskipTests package && mkdir /out && cd /out && jar -xf /build/target/saas-platform-0.1.0-SNAPSHOT.jar

# Download only the target architecture. Verify identical bytes on either source.
FROM maven-base AS apt-security
ARG TARGETARCH
COPY backend/fetch-apt-security.sh /tmp/fetch-apt-security.sh
RUN sh /tmp/fetch-apt-security.sh "$TARGETARCH" /artifacts

FROM eclipse-temurin:21.0.13_9-jre-jammy@sha256:1eac8b8fee11ca7d6725a48bc5d41992ed1561504ebae25490d2d062847e8269
# Install authenticated package bytes without storing the .deb archives in the runtime image.
RUN --mount=type=bind,from=apt-security,source=/artifacts,target=/tmp/apt-security,ro \
    set -eu; \
    dpkg --install /tmp/apt-security/libapt-pkg6.0.deb /tmp/apt-security/apt.deb; \
    test "$(dpkg-query -W -f='${Version}' apt)" = 2.4.15ubuntu0.1; \
    test "$(dpkg-query -W -f='${Version}' libapt-pkg6.0)" = 2.4.15ubuntu0.1
# Keep the installed Jammy glibc packages at or above the security release.
RUN set -eu; \
    apt-get -o Acquire::Retries=3 update; \
    DEBIAN_FRONTEND=noninteractive apt-get -o Acquire::Retries=3 install -y \
        --no-install-recommends --only-upgrade libc6 libc-bin locales; \
    for package in libc6 libc-bin locales; do \
        dpkg --compare-versions "$(dpkg-query -W -f='${Version}' "$package")" ge 2.35-0ubuntu3.19; \
    done; \
    rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /out/BOOT-INF/lib/ /app/lib/
COPY --from=build /out/BOOT-INF/classes/ /app/classes/
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-cp", "/app/classes:/app/lib/*"]
CMD ["com.acme.saas.SaasApplication"]
