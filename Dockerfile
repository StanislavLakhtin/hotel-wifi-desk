# The application is built by send.sh on a workstation: the server also runs the hotel's energy and must stay idle.
FROM eclipse-temurin:25-jre
RUN mkdir /data && chown 1000:1000 /data
COPY build/install/hotel-wifi-desk /app
USER 1000:1000
VOLUME /data
ENV DESK_DATABASE=/data/desk.db JAVA_OPTS="-XX:MaxRAMPercentage=60"
ENTRYPOINT ["/app/bin/hotel-wifi-desk"]
