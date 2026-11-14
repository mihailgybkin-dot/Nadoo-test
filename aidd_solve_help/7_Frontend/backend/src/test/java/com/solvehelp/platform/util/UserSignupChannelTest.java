package com.solvehelp.platform.util;

import com.solvehelp.platform.domain.User;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UserSignupChannelTest {

    @Test
    void vkOnly_noEmailNoPhone() {
        User u = new User();
        u.setVkUserId("135547755");
        assertEquals(UserSignupChannel.VK, UserSignupChannel.of(u));
    }

    @Test
    void vkWithEmailFromVk_noPassword() {
        User u = new User();
        u.setVkUserId("1");
        u.setEmail("user@mail.ru");
        assertEquals(UserSignupChannel.VK, UserSignupChannel.of(u));
    }

    @Test
    void emailPassword_evenIfVkLinkedLater() {
        User u = new User();
        u.setEmail("user@mail.ru");
        u.setPasswordHash("$2a$10$not-a-real-hash");
        u.setVkUserId("99");
        assertEquals(UserSignupChannel.EMAIL, UserSignupChannel.of(u));
    }

    @Test
    void phoneSms() {
        User u = new User();
        u.setPhone("+79001234567");
        assertEquals(UserSignupChannel.PHONE, UserSignupChannel.of(u));
    }

    @Test
    void unknownWhenEmpty() {
        assertEquals(UserSignupChannel.UNKNOWN, UserSignupChannel.of(new User()));
        assertEquals(UserSignupChannel.UNKNOWN, UserSignupChannel.of(null));
    }
}
