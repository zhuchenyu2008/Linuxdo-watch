FROM rust:1.95.0-bookworm@sha256:6258907abe69656e41cd992e0b705cdcfabcbbe3db374f92ed2d47121282d4a1
RUN apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install --no-install-recommends -y cmake ninja-build libclang-dev && rustup target add armv7-linux-androideabi
RUN curl -fsSL --retry 3 https://dl.google.com/android/repository/android-ndk-r27c-linux.zip -o /tmp/ndk.zip && \
    echo "59c2f6dc96743b5daf5d1626684640b20a6bd2b1d85b13156b90333741bad5cc  /tmp/ndk.zip" | sha256sum -c - && \
    unzip -q /tmp/ndk.zip -d /opt && rm /tmp/ndk.zip
WORKDIR /work
COPY native-ech/Cargo.toml native-ech/Cargo.lock ./
RUN mkdir src && touch src/lib.rs && cargo fetch --locked
COPY native-ech/src/ ./src/
COPY tools/armv7.sh ./
RUN bash armv7.sh && cargo test --locked --offline --lib -- --test-threads=1
FROM scratch
COPY --from=0 /out/ /
