package com.ontoiq.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 站点鉴权账户配置（前缀 ontoiq.security）。
 * 账户不代表数据库账户；仅用于控制 API 访问，密码通过环境变量或 local.yml 提供，不进仓库。
 */
@ConfigurationProperties(prefix = "ontoiq.security")
public class SecurityProperties {

    public static class Account {
        private String username;
        private String password;
        private List<String> roles = new ArrayList<>();

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public List<String> getRoles() {
            return roles;
        }

        public void setRoles(List<String> roles) {
            this.roles = roles;
        }
    }

    private List<Account> users = new ArrayList<>();

    public List<Account> getUsers() {
        return users;
    }

    public void setUsers(List<Account> users) {
        this.users = users;
    }

    /** 启动校验：至少一个账户；用户名/密码非空；每个角色非空且以 ROLE_ 前缀书写。 */
    public static void validate(List<Account> users) {
        if (users == null || users.isEmpty()) {
            throw new IllegalStateException("ontoiq.security.users 未配置账户，请设置 local.yml 或环境变量 ONTOIQ_ADMIN_USERNAME/ONTOIQ_ADMIN_PASSWORD");
        }
        for (Account u : users) {
            if (u.getUsername() == null || u.getUsername().isBlank()) {
                throw new IllegalStateException("ontoiq.security.users[].username 不能为空");
            }
            if (u.getPassword() == null || u.getPassword().isBlank()) {
                throw new IllegalStateException("ontoiq.security.users[].password 不能为空，请通过 local.yml 或环境变量 ONTOIQ_ADMIN_PASSWORD 设置");
            }
            if (u.getRoles() == null || u.getRoles().isEmpty()) {
                throw new IllegalStateException("ontoiq.security.users[" + u.getUsername() + "].roles 不能为空");
            }
            for (String role : u.getRoles()) {
                if (role == null || role.isBlank() || !role.startsWith("ROLE_")) {
                    throw new IllegalStateException("ontoiq.security.users[" + u.getUsername() + "].roles 需以 ROLE_ 前缀书写: "
                            + role + "（写 ROLE_ADMIN 而非 ADMIN）");
                }
            }
        }
    }
}