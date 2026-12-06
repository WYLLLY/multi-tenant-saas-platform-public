FROM maven:3.9.11-eclipse-temurin-21@sha256:6fdc855a6ed81d288ca7ca37ac6ff5e9308b612485c0801d70b25a858c83d237 AS build
WORKDIR /build
COPY backend/pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY backend/src ./src
RUN mvn -B -ntp -DskipTests package && mkdir /out && cd /out && jar -xf /build/target/saas-platform-0.1.0-SNAPSHOT.jar

# Freeze Ubuntu Jammy security artifacts by snapshot, architecture and verified SHA-256.
FROM scratch AS apt-security-amd64
ADD --checksum=sha256:2d4db9a3017c5364e50af5bc2f0c76828b52933b682eff4728f1211e081c6736 \
    https://snapshot.ubuntu.com/ubuntu/20261205T230000Z/pool/main/a/apt/apt_2.4.15ubuntu0.1_amd64.deb /apt.deb
ADD --checksum=sha256:3a6fbab029e15ca7b8da642c17ec110995a6e3a0bc40eaa08e239cfc94d6c426 \
    https://snapshot.ubuntu.com/ubuntu/20261205T230000Z/pool/main/a/apt/libapt-pkg6.0_2.4.15ubuntu0.1_amd64.deb /libapt-pkg6.0.deb

FROM scratch AS apt-security-arm64
ADD --checksum=sha256:9a055d9f6488184c7b57765c44bb6929f8f34b955172f8c03bd44bcce0712593 \
    https://snapshot.ubuntu.com/ubuntu/20261205T230000Z/pool/main/a/apt/apt_2.4.15ubuntu0.1_arm64.deb /apt.deb
ADD --checksum=sha256:92778c09fcd7f6f21a50ae80bb939364cb6eabb2a9753ed09f9f18af4fdd18cc \
    https://snapshot.ubuntu.com/ubuntu/20261205T230000Z/pool/main/a/apt/libapt-pkg6.0_2.4.15ubuntu0.1_arm64.deb /libapt-pkg6.0.deb

FROM apt-security-$TARGETARCH AS apt-security

FROM eclipse-temurin:21.0.13_9-jre-jammy@sha256:1eac8b8fee11ca7d6725a48bc5d41992ed1561504ebae25490d2d062847e8269
# Install authenticated package bytes without storing the .deb archives in the runtime image.
RUN --mount=type=bind,from=apt-security,source=/,target=/tmp/apt-security,ro \
    set -eu; \
    dpkg --install /tmp/apt-security/libapt-pkg6.0.deb /tmp/apt-security/apt.deb; \
    test "$(dpkg-query -W -f='${Version}' apt)" = 2.4.15ubuntu0.1; \
    test "$(dpkg-query -W -f='${Version}' libapt-pkg6.0)" = 2.4.15ubuntu0.1
WORKDIR /app
COPY --from=build /out/BOOT-INF/lib/ /app/lib/
COPY --from=build /out/BOOT-INF/classes/ /app/classes/
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-cp", "/app/classes:/app/lib/*"]
CMD ["com.acme.saas.SaasApplication"]
