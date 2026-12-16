package org.paykesho.backoffice.client.dto;

import lombok.Getter;
import lombok.Setter;

import javax.validation.constraints.*;
import java.math.BigDecimal;

@Getter
@Setter
public class ClientOnboardingForm {
    @NotNull
    private Integer organizationId;
    @NotBlank @Size(max = 245)
    private String employeeName;
    @NotBlank @Pattern(regexp = "^[0-9]{6}/[0-9]{2}/[0-9]{1}$")
    private String nrc;
    @NotBlank @Pattern(regexp = "^[0-9]{10}$")
    private String tpin;
    @NotBlank @Pattern(regexp = "^[A-Za-z0-9/-]{1,20}$")
    private String manNumber;
    @NotBlank @Email @Size(max = 45)
    private String email;
    @NotBlank @Pattern(regexp = "^[0-9]{10}$")
    private String phoneNumber;
    @NotNull @DecimalMin("0.01") @Digits(integer = 15, fraction = 2)
    private BigDecimal clientIncome;
}
