# Build: imagem maven (o maven-wrapper.jar fica fora do git)
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package

# Runtime
FROM eclipse-temurin:21-jre
WORKDIR /app
# A pasta precisa existir na imagem com dono "app": quando o volume nomeado é montado vazio pela primeira vez,
# o Docker copia o conteúdo e as permissões dela. Sem isso o volume nasce como root e o upload falha
RUN groupadd --system app && useradd --system --gid app app \
    && mkdir -p /app/storage && chown app:app /app/storage
COPY --from=build /build/target/*.jar app.jar
USER app
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -Duser.timezone=America/Sao_Paulo"
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
