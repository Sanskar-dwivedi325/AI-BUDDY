import { useState } from 'react';
import { getCountries, getCountryCallingCode, parsePhoneNumberFromString } from 'libphonenumber-js/max';
import type { CountryCode } from 'libphonenumber-js/max';
import { dottedEmailHint, dottedEmailPattern, InputError } from './AuthForm';

const names = new Intl.DisplayNames(['en'], { type: 'region' });
const countries = getCountries().map(code => ({
  code,
  name: names.of(code) ?? code,
  flag: String.fromCodePoint(...Array.from(code, letter => 127397 + letter.charCodeAt(0))),
  dial: getCountryCallingCode(code),
})).sort((left, right) => left.name.localeCompare(right.name));

export function ProfileContactFields({ phone, email }: { phone: string | null; email: string | null }) {
  const parsed = phone ? parsePhoneNumberFromString(phone, { extract: false }) : undefined;
  const [country, setCountry] = useState<CountryCode | ''>(parsed?.country ?? '');
  return <>
    <label>Contact email<input name="contactEmail" type="email" autoComplete="email" maxLength={254}
      defaultValue={email ?? ''} pattern={dottedEmailPattern} title={dottedEmailHint} /></label>
    <label>Phone country<select name="phoneCountry" autoComplete="tel-country-code" value={country}
      onChange={event => setCountry(event.target.value as CountryCode | '')}>
      <option value="">Select country</option>
      {countries.map(({ code, name, flag, dial }) => <option key={code} value={code}>
        {flag} {name} (+{dial})
      </option>)}
    </select></label>
    <label>Phone number<input name="phone" type="tel" autoComplete="tel" maxLength={32}
      defaultValue={(parsed?.country ? parsed.formatNational() : phone) ?? ''} /></label>
  </>;
}

export function normalizeProfileContact(fields: FormData, previous: string | null) {
  const phone = String(fields.get('phone') ?? '').trim();
  const country = String(fields.get('phoneCountry') ?? '') as CountryCode | '';
  const parsed = phone ? parsePhoneNumberFromString(phone, { defaultCountry: country || undefined, extract: false }) : undefined;
  if (parsed?.isValid() && !parsed.ext && (!country || !parsed.country || parsed.country === country)) {
    fields.set('phone', parsed.number);
  } else if (phone && (country || phone !== previous)) {
    throw new InputError('Enter a valid phone number for the selected country.');
  }
  fields.set('contactEmail', String(fields.get('contactEmail') ?? '').trim());
}
