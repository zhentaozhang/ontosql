# ----------------------------------------------------------------------------
# OntoIQ 多阶段 Dockerfile
# Stage 1: 构建阶段（Maven + JDK 21）
# ----------------------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21-alpine AS builder
WORKDIR /workspace

# 预拉取依赖，加速后续重复构建
COPY pom.xml .
RUN mvn dependency:go-offline -B

# 复制源码并构建 Fat JAR
COPY src ./src
RUN mvn clean package -DskipTests -B

# ----------------------------------------------------------------------------
# Stage 2: 运行阶段（轻量 Temurin JRE 21 Alpine）
# ----------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# 创建非 root 账号与用户组
RUN addgroup -S appgroup && adduser -S appuser -G appgroup

# 复制可执行 JAR
COPY --from=builder /workspace/target/ontoiq-1.0.0.jar app.jar

# 关键运行时环境变量默认值
ENV ONTOIQ_BIND_ADDRESS=0.0.0.0 \
    SERVER_PORT=8080 \
    TZ=Asia/Shanghai

EXPOSE 8080

# 切换为非 root 账号
USER appuser

# 内置健康检查探针（使用 wget 检查 Actuator health 端点）
HEALTHCHECK --interval=15s --timeout=3s --retries=3 --start-period=30s \
  CMD wget -q --spider http://127.0.0.1:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-XX:+UseG1GC", "-XX:MaxRAMPercentage=75.0", "-Dfile.encoding=UTF-8", "-jar", "app.jar"]
