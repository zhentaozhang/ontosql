package com.ontoiq.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("站点安全配置属性校验单测")
class SecurityPropertiesTest {

    @Test
    @DisplayName("用户列表为 null 时抛出 IllegalStateException")
    void validate_WhenUsersNull_ThrowsIllegalState() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> SecurityProperties.validate(null));
        assertTrue(ex.getMessage().contains("未配置账户"), "异常信息应包含引导设置账户的提示");
    }

    @Test
    @DisplayName("用户列表为空列表时抛出 IllegalStateException")
    void validate_WhenUsersEmpty_ThrowsIllegalState() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> SecurityProperties.validate(Collections.emptyList()));
        assertTrue(ex.getMessage().contains("未配置账户"), "异常信息应包含引导设置账户的提示");
    }

    @Test
    @DisplayName("用户名为空或全空格时拦截")
    void validate_WhenUsernameBlank_ThrowsIllegalState() {
        SecurityProperties.Account acc = new SecurityProperties.Account();
        acc.setUsername("   ");
        acc.setPassword("validPass123");
        acc.setRoles(List.of("ROLE_ADMIN"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> SecurityProperties.validate(List.of(acc)));
        assertTrue(ex.getMessage().contains("username 不能为空"));
    }

    @Test
    @DisplayName("密码为空或全空格时拦截")
    void validate_WhenPasswordBlank_ThrowsIllegalState() {
        SecurityProperties.Account acc = new SecurityProperties.Account();
        acc.setUsername("admin");
        acc.setPassword("");
        acc.setRoles(List.of("ROLE_ADMIN"));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> SecurityProperties.validate(List.of(acc)));
        assertTrue(ex.getMessage().contains("password 不能为空"));
    }

    @Test
    @DisplayName("角色列表为空时拦截")
    void validate_WhenRolesEmpty_ThrowsIllegalState() {
        SecurityProperties.Account acc = new SecurityProperties.Account();
        acc.setUsername("admin");
        acc.setPassword("pass");
        acc.setRoles(Collections.emptyList());

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> SecurityProperties.validate(List.of(acc)));
        assertTrue(ex.getMessage().contains("roles 不能为空"));
    }

    @Test
    @DisplayName("角色名称未以 ROLE_ 前缀书写时拦截并给出提示")
    void validate_WhenRoleWithoutPrefix_ThrowsIllegalState() {
        SecurityProperties.Account acc = new SecurityProperties.Account();
        acc.setUsername("admin");
        acc.setPassword("pass");
        acc.setRoles(List.of("ADMIN")); // 误写为 ADMIN，缺少 ROLE_ 前缀

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> SecurityProperties.validate(List.of(acc)));
        assertTrue(ex.getMessage().contains("ROLE_"), "异常提示应告知必须以 ROLE_ 前缀书写");
    }

    @Test
    @DisplayName("配置完整合规时正常放行")
    void validate_WhenValidConfig_DoesNotThrow() {
        SecurityProperties.Account acc1 = new SecurityProperties.Account();
        acc1.setUsername("admin");
        acc1.setPassword("ontoiq-demo");
        acc1.setRoles(List.of("ROLE_ADMIN", "ROLE_USER"));

        SecurityProperties.Account acc2 = new SecurityProperties.Account();
        acc2.setUsername("viewer");
        acc2.setPassword("viewer-pass");
        acc2.setRoles(List.of("ROLE_USER"));

        assertDoesNotThrow(() -> SecurityProperties.validate(List.of(acc1, acc2)));
    }

    @Test
    @DisplayName("属性 Bean 的 getter 和 setter 正常存取")
    void propertiesGetterSetter() {
        SecurityProperties props = new SecurityProperties();
        SecurityProperties.Account acc = new SecurityProperties.Account();
        acc.setUsername("u1");
        acc.setPassword("p1");
        acc.setRoles(List.of("ROLE_ADMIN"));
        props.setUsers(List.of(acc));

        assertEquals(1, props.getUsers().size());
        assertEquals("u1", props.getUsers().get(0).getUsername());
        assertEquals("p1", props.getUsers().get(0).getPassword());
        assertEquals(List.of("ROLE_ADMIN"), props.getUsers().get(0).getRoles());
    }
}
