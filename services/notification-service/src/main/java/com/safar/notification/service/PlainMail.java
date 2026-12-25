package com.safar.notification.service;

import org.springframework.web.util.HtmlUtils;

/** EmailGateway sends HTML: this keeps plain text readable and stops typed text acting as HTML. */
public final class PlainMail {
    private PlainMail() {}

    public static String html(String text) {
        return HtmlUtils.htmlEscape(text, "UTF-8").replace("\n", "<br>\n");
    }
}
