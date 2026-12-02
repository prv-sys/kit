# syntax = docker/dockerfile:1.2
FROM <% if xtdb? %>clojure:temurin-21-tools-deps<% else %>clojure:openjdk-17<% endif %> AS build

WORKDIR /
COPY . /

RUN clj -Sforce -T:build all

FROM azul/zulu-openjdk-alpine:<% if xtdb? %>21

# XTDB 2 (Apache Arrow/Netty) needs these JVM flags
ENV JAVA_OPTS="--add-opens=java.base/java.nio=ALL-UNNAMED -Dio.netty.tryReflectionSetAccessible=true -Dio.netty.noUnsafe=false"<% else %>17<% endif %>

COPY --from=build /target/<<name>>-standalone.jar /<<name>>/<<name>>-standalone.jar

EXPOSE $PORT

ENTRYPOINT exec java $JAVA_OPTS -jar /<<name>>/<<name>>-standalone.jar
