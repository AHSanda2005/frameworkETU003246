package com.example.util;

import javax.servlet.http.HttpSession;

public class SessionWrapper {

    private HttpSession httpSession;

    public SessionWrapper(HttpSession httpSession) {
        this.httpSession = httpSession;
    }

    public void set(String key, Object value) {
        httpSession.setAttribute(key, value);
    }

    public Object get(String key) {
        return httpSession.getAttribute(key);
    }

    public void remove(String key) {
        httpSession.removeAttribute(key);
    }

    public void invalidate() {
        httpSession.invalidate();
    }
}
