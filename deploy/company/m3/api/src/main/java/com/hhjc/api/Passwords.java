package com.hhjc.api;

public final class Passwords {
    private Passwords() {}

    public static boolean strong(String password, int minLength) {
        if (password == null || password.length() < minLength) return false;
        boolean upper = false, lower = false, digit = false, symbol = false;
        for (char ch : password.toCharArray()) {
            if (Character.isUpperCase(ch)) upper = true;
            else if (Character.isLowerCase(ch)) lower = true;
            else if (Character.isDigit(ch)) digit = true;
            else symbol = true;
        }
        return upper && lower && digit && symbol;
    }
}
