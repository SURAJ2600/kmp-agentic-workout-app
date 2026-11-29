# Firebase Auth emulator for local dev. The "demo-" project id runs fully offline and never touches a real
# Firebase project. firebase-tools is pinned; it needs Java 21 for the emulator suite.
FROM node:24-trixie-slim

RUN apt-get update \
 && apt-get install -y --no-install-recommends openjdk-21-jre-headless \
 && rm -rf /var/lib/apt/lists/*

RUN npm install -g firebase-tools@15.36.0 \
 && firebase setup:emulators:ui # bake the Emulator UI into the image so start-up needs no download

WORKDIR /emulator
COPY firebase.json .

EXPOSE 9099 4000
CMD ["firebase", "emulators:start", "--only", "auth", "--project", "demo-yeahbuddy"]
