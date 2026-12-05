package com.supportdesk;

import java.util.concurrent.ThreadLocalRandom;

/** Unique staff usernames for tests, in the format User.username accepts (two lowercase names joined by '.'). */
public final class TestUsernames
{
    private TestUsernames()
    {
    }

    public static String unique(String first)
    {
        StringBuilder last = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            last.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        return first + "." + last;
    }
}
