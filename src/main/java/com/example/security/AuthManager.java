package com.example.security;

import com.example.annotation.Authorized;

import javax.servlet.http.HttpSession;
import java.util.Arrays;
import java.util.Properties;

public class AuthManager {

    public static AuthorizationResult check(
            HttpSession session,
            Authorized auth,
            Properties config
    ) {

        String authKey = config.getProperty("auth.session.authenticated");
        String roleKey = config.getProperty("auth.session.role");

        Boolean authenticated = (Boolean) session.getAttribute(authKey);
        String role = (String) session.getAttribute(roleKey);

        if (Arrays.asList(auth.roles()).contains("all")) {
            return AuthorizationResult.ALLOWED;
        }

        if (authenticated == null || !authenticated) {
            return AuthorizationResult.UNAUTHENTICATED;
        }

        if (!Arrays.asList(auth.roles()).contains(role)) {
            return AuthorizationResult.FORBIDDEN;
        }

        return AuthorizationResult.ALLOWED;
    }
}
