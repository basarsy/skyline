package com.basarsy.skyline.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * @param deviceToken optional: the token an earlier login to this account returned to this browser. It skips the
 *     account's login delay (the password is still checked)
 */
public record LoginRequest(
        @NotBlank @Email String email, @NotBlank String password, @Size(max = 64) String deviceToken) {}
