FROM amazoncorretto:25-al2023-headless

WORKDIR /app

COPY LICENSE NOTICE ./
COPY auction-house/target/lib lib
COPY auction-house/target/auction-house.jar .

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "auction-house.jar"]
CMD ["proxy:8124"]
