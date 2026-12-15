package com.aibuddy.lms.identity;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import org.springframework.http.HttpStatus;

final class ProfileContact {
    private static final PhoneNumberUtil PHONES = PhoneNumberUtil.getInstance();

    private ProfileContact() {}

    static String phone(String input, String country, String previous) {
        if (input == null || input.isBlank()) return null;
        String value = input.strip();
        if (value.matches("[+0-9() .-]+")) {
            try {
                var number = PHONES.parse(value, country);
                if (PHONES.isValidNumber(number) && !number.hasExtension()
                        && (country == null || country.isBlank() || PHONES.isValidNumberForRegion(number, country))) {
                    return PHONES.format(number, PhoneNumberUtil.PhoneNumberFormat.E164);
                }
            } catch (NumberParseException ignored) {
                // An unchanged legacy value must not block unrelated profile updates.
            }
        }
        if ((country == null || country.isBlank()) && value.equals(previous)) return previous;
        throw invalidPhone();
    }

    private static IdentityProblem invalidPhone() {
        return new IdentityProblem(HttpStatus.BAD_REQUEST, "INVALID_PROFILE_PHONE",
                "Enter a valid phone number for the selected country.");
    }
}
