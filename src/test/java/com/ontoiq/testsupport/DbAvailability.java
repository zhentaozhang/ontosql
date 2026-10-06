package com.ontoiq.testsupport;

import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 集成测试数据库可用性守卫：
 * 当环境中的 MySQL 不可达时跳过 *IT，避免无库环境下 mvn verify 直接失败。
 * 主机与端口沿用 ONTOIQ_DB_HOST / ONTOIQ_DB_PORT（默认 127.0.0.1:3306）。
 */
public final class DbAvailability {

    private static final String HOST = System.getenv().getOrDefault("ONTOIQ_DB_HOST", "127.0.0.1");
    private static final int PORT = Integer.parseInt(System.getenv().getOrDefault("ONTOIQ_DB_PORT", "3306"));

    private DbAvailability() {
    }

    public static boolean reachable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, PORT), 500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
