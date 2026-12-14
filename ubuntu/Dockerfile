# A stock Ubuntu 24.04 with what CI installs, to build the example binaries that run on a typical
# Linux system (`./sbta examplesDist`) from machines whose own binaries can't, such as NixOS.
# See DEV.md for the docker run command.
FROM ubuntu:24.04

ENV DEBIAN_FRONTEND=noninteractive
COPY packages.txt /tmp/packages.txt
RUN apt-get update \
 && grep -v '^#' /tmp/packages.txt | grep . | xargs apt-get install -y --no-install-recommends \
 && apt-get install -y --no-install-recommends ca-certificates \
 && rm -rf /var/lib/apt/lists/*

# Containers run no systemd. GNOME Shell takes /run/systemd/seats as a sign that logind is
# running and fails starting without it, so remove it; it then uses its non-systemd path. The
# e2e tests also need a system D-Bus, which `dbus-daemon --system --fork` starts.
RUN rm -rf /run/systemd/seats

# Temurin JDK 25, as actions/setup-java installs in CI.
RUN curl -fsSL "https://api.adoptium.net/v3/binary/latest/25/ga/linux/x64/jdk/hotspot/normal/eclipse" -o /tmp/jdk.tgz \
 && mkdir -p /opt/jdk && tar xzf /tmp/jdk.tgz -C /opt/jdk --strip-components=1 && rm /tmp/jdk.tgz
ENV JAVA_HOME=/opt/jdk PATH=/opt/jdk/bin:$PATH

# The latest stable Rust, which GPUI requires.
ENV RUSTUP_HOME=/opt/rustup CARGO_HOME=/opt/cargo PATH=/opt/cargo/bin:$PATH
RUN curl -fsSL https://sh.rustup.rs | sh -s -- -y --profile minimal --default-toolchain stable \
 && chmod -R a+rwX /opt/rustup /opt/cargo

WORKDIR /work
