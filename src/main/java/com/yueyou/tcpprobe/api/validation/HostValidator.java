package com.yueyou.tcpprobe.api.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.net.InetAddress;
import java.net.UnknownHostException;

public class HostValidator implements ConstraintValidator<ValidHost, String> {
    @Override
    public boolean isValid(String host, ConstraintValidatorContext context) { return valid(host); }

    public static boolean valid(String host) {
        if (host == null || host.isEmpty() || host.length() > 253 || !host.matches("[A-Za-z0-9.:-]+")) return false;
        if (host.contains(":")) {
            if (!host.matches("[0-9A-Fa-f:.]+")) return false;
            try { InetAddress.getByName(host); return true; } // Colon-only syntax forces literal parsing, never DNS.
            catch (UnknownHostException ex) { return false; }
        }
        if (host.matches("[0-9.]+")) {
            String[] octets = host.split("\\.", -1);
            if (octets.length != 4) return false;
            for (String octet : octets) {
                if (octet.isEmpty() || octet.length() > 3 || (octet.length() > 1 && octet.startsWith("0"))) return false;
                if (Integer.parseInt(octet) > 255) return false;
            }
            return true;
        }
        String name = host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
        for (String label : name.split("\\.", -1)) {
            if (!label.matches("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")) return false;
        }
        return true;
    }
}
