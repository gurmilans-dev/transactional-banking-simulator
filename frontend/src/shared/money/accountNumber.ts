// Account numbers of the simulator (domain model §4.6): "FB", two check digits, twelve digits. The mod 97
// check of IBANs catches a typing error before any request.

export function normalizeAccountNumber(input: string): string {
  return input.replace(/\s+/g, '').toUpperCase();
}

export function isValidAccountNumber(input: string): boolean {
  const value = normalizeAccountNumber(input);
  if (!/^FB\d{14}$/.test(value)) {
    return false;
  }
  const rearranged = value.slice(4) + value.slice(0, 4);
  let remainder = 0;
  for (const character of rearranged) {
    const digits = /[A-Z]/.test(character) ? String(character.charCodeAt(0) - 55) : character;
    for (const digit of digits) {
      remainder = (remainder * 10 + Number(digit)) % 97;
    }
  }
  return remainder === 1;
}

/** "FB97000000000001" → "FB97 0000 0000 0001", for display only. */
export function formatAccountNumber(value: string): string {
  return value.replace(/(.{4})(?=.)/g, '$1 ');
}
