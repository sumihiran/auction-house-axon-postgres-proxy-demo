FROM amazoncorretto:25-al2023-headless

WORKDIR /app

COPY LICENSE NOTICE ./
COPY load-generator/target/lib lib
COPY load-generator/target/load-generator.jar .

ENTRYPOINT ["java", "-jar", "load-generator.jar"]
CMD ["run", "proxy:8124", "http://auction-house:8080", "500:60", "30", "/results/results.json"]
