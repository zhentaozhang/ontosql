package com.ontoiq.testsupport;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 集成测试 MySQL 容器基类。
 *
 * <p>由 Testcontainers 全权负责数据库的拉起与初始化：镜像与参数对齐
 * {@code docker-compose.yml}（mysql:8.0、demo/demo、库 ontoiq），并把
 * {@code src/main/resources/db} 挂到 {@code /docker-entrypoint-initdb.d}，
 * 由镜像入口按 01~04 序号自动建表灌数据。</p>
 *
 * <p>容器以「进程级单例」方式懒加载（不用 {@code @Container}）：所有 *IT
 * 共享同一个容器与同一个连接地址，避免 Spring TestContext 缓存复用时因容器
 * 重启换端口而失效；生命周期结束由 Testcontainers 的 Ryuk 回收。</p>
 *
 * <p>{@code @Testcontainers(disabledWithoutDocker = true)} 保证无 Docker
 * 环境下自动跳过全部集成测试，{@code mvn verify} 保持绿色。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
public abstract class MySqlContainerBase {

    private static final String IMAGE = "mysql:8.0";
    private static final String DATABASE = "ontoiq";
    private static final String USERNAME = "demo";
    private static final String PASSWORD = "demo";
    private static final String INIT_SCRIPTS_CONTAINER_PATH = "/docker-entrypoint-initdb.d";

    /** 与 application.yml 中 spring.datasource.url 的查询参数保持一致。 */
    private static final String JDBC_PARAMS =
            "?useUnicode=true&characterEncoding=utf8&connectionTimeZone=Asia/Shanghai"
                    + "&useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true";

    private static MySQLContainer<?> container;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        MySQLContainer<?> mysql = container();
        registry.add("spring.datasource.url", () -> jdbcUrl(mysql));
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    private static synchronized MySQLContainer<?> container() {
        if (container == null) {
            MySQLContainer<?> mysql = new MySQLContainer<>(IMAGE)
                    .withDatabaseName(DATABASE)
                    .withUsername(USERNAME)
                    .withPassword(PASSWORD)
                    .withCopyFileToContainer(
                            MountableFile.forHostPath(resolveInitScriptsDir()),
                            INIT_SCRIPTS_CONTAINER_PATH);
            mysql.start();
            container = mysql;
        }
        return container;
    }

    private static String jdbcUrl(MySQLContainer<?> mysql) {
        return "jdbc:mysql://" + mysql.getHost() + ":" + mysql.getMappedPort(MySQLContainer.MYSQL_PORT)
                + "/" + DATABASE + JDBC_PARAMS;
    }

    /**
     * 优先从 classpath 定位已构建的 {@code db} 目录（target/classes/db），
     * 回退到相对项目根目录的源码资源路径。
     */
    private static Path resolveInitScriptsDir() {
        URL resource = MySqlContainerBase.class.getClassLoader().getResource("db");
        if (resource != null && "file".equals(resource.getProtocol())) {
            try {
                Path dir = Paths.get(resource.toURI());
                if (Files.isDirectory(dir)) {
                    return dir;
                }
            } catch (URISyntaxException ignored) {
                // 回退到项目相对路径
            }
        }
        return Paths.get("src/main/resources/db").toAbsolutePath();
    }
}
