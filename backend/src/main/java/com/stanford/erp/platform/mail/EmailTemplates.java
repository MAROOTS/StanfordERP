package com.stanford.erp.platform.mail;

import java.time.Duration;
import org.springframework.web.util.HtmlUtils;

public final class EmailTemplates {
    private EmailTemplates() {}

    public static EmailMessage invitation(String to, String tenantName, String inviterName, String link, Duration ttl) {
        String tenant = oneLine(tenantName);
        String inviter = oneLine(inviterName);
        String expiry = "This link works once and expires in " + humanize(ttl)
                + ". If you were not expecting it, you can ignore this email.";
        String text = inviter + " invited you to join " + tenant + " on StanfordERP.\n\n"
                + "Accept the invitation and create your account:\n" + link + "\n\n" + expiry + "\n";
        String html = layout("You are invited to " + tenant,
                "<strong>" + esc(inviter) + "</strong> invited you to join <strong>" + esc(tenant)
                        + "</strong> on StanfordERP.",
                "Accept invitation", link, expiry);
        return new EmailMessage(to, oneLine(inviter + " invited you to " + tenant + " on StanfordERP"), text, html);
    }

    public static EmailMessage passwordReset(String to, String name, String link, Duration ttl) {
        String expiry = "This link works once and expires in " + humanize(ttl)
                + ". If you did not ask for this, you can ignore this email; your password stays the same.";
        String text = "Hello " + oneLine(name) + ",\n\nSomeone asked to reset your StanfordERP password. "
                + "Choose a new one here:\n" + link + "\n\n" + expiry + "\n";
        String html = layout("Reset your password",
                "Hello " + esc(oneLine(name)) + ", someone asked to reset your StanfordERP password.",
                "Choose a new password", link, expiry);
        return new EmailMessage(to, "Reset your StanfordERP password", text, html);
    }

    private static String layout(String heading, String bodyHtml, String button, String link, String footer) {
        return """
                <div style="font-family:-apple-system,Segoe UI,Roboto,sans-serif;background:#f8fafc;padding:32px">
                  <div style="max-width:520px;margin:0 auto;background:#ffffff;border:1px solid #e2e8f0;border-radius:16px;padding:32px">
                    <div style="font-size:18px;font-weight:700;color:#4f46e5;margin-bottom:24px">StanfordERP</div>
                    <h1 style="font-size:20px;margin:0 0 12px;color:#0f172a">%s</h1>
                    <p style="font-size:15px;line-height:1.6;color:#334155;margin:0 0 24px">%s</p>
                    <a href="%s" style="display:inline-block;background:#4f46e5;color:#ffffff;text-decoration:none;font-weight:600;padding:12px 20px;border-radius:10px">%s</a>
                    <p style="font-size:12px;line-height:1.6;color:#64748b;margin:24px 0 0">%s<br>Button not working? Paste this link into your browser:<br>%s</p>
                  </div>
                </div>
                """.formatted(esc(heading), bodyHtml, esc(link), esc(button), esc(footer), esc(link));
    }

    /** Names come from users: escape them for HTML, and keep them on one line for headers. */
    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s);
    }

    private static String oneLine(String s) {
        return s.replaceAll("[\\r\\n\\p{Cntrl}]+", " ").trim();
    }

    private static String humanize(Duration ttl) {
        long days = ttl.toDays();
        if (days >= 1) {
            return days + (days == 1 ? " day" : " days");
        }
        long hours = Math.max(1, ttl.toHours());
        return hours + (hours == 1 ? " hour" : " hours");
    }
}