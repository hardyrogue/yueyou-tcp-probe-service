package com.yueyou.tcpprobe.api.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = HostValidator.class)
public @interface ValidHost {
    String message() default "host must be an IP literal or ASCII DNS name without a URL, port or whitespace";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
