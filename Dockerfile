# The Web App with its scan engine. Build and run it with "npm run docker:build" and "npm run docker:run" in web/.

FROM node:24-bookworm-slim AS node

FROM eclipse-temurin:25-jdk AS build
RUN apt-get update && apt-get install -y --no-install-recommends curl unzip && rm -rf /var/lib/apt/lists/*
COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm
WORKDIR /app
# The engine and the packages are large and seldom change, so each has a layer of its own.
COPY fetch-zap.sh ./
COPY tools tools
COPY engine-addon engine-addon
RUN ./fetch-zap.sh
COPY web/package.json web/package-lock.json web/
RUN cd web && npm ci --no-audit --no-fund
COPY build.sh ./
COPY lib lib
COPY src src
COPY web web
# build.sh leaves the pages out when they fail to build; an image without them is of no use.
RUN ./build.sh && jar tf dist/opensuite.jar | grep -qx opensuite/web/static/index.html

# A JDK and not a JRE: the application compiles the user's scripts.
FROM eclipse-temurin:25-jdk
RUN apt-get update && apt-get install -y --no-install-recommends socat && rm -rf /var/lib/apt/lists/* \
    && useradd --system --home-dir /data --shell /usr/sbin/nologin opensuite \
    && install -d -o opensuite -g opensuite -m 700 /data
WORKDIR /app
COPY --from=build /app/engine engine
COPY --from=build /app/dist/opensuite.jar dist/opensuite.jar
COPY run-web.sh LICENSE CREDITS.md ./
COPY docker/web-entrypoint.sh docker/web-entrypoint.sh
USER opensuite
VOLUME /data
ENTRYPOINT ["/app/docker/web-entrypoint.sh"]
