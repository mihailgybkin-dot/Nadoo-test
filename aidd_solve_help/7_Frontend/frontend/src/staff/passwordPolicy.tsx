import { Icon } from '../ui/Icon'

/** Те же правила, что StaffPasswordPolicy на бэке: 12–20 знаков, A-z, цифры, спецсимволы, без пробелов. */
export function staffPasswordChecks(password: string): Array<{ label: string; ok: boolean }> {
  const chars = [...password]
  return [
    { label: 'От 12 до 20 знаков', ok: password.length >= 12 && password.length <= 20 },
    {
      label: 'Заглавные и строчные буквы',
      ok: chars.some((c) => c !== c.toLowerCase()) && chars.some((c) => c !== c.toUpperCase()),
    },
    { label: 'Есть цифры', ok: /\d/.test(password) },
    { label: 'Есть спецсимволы', ok: chars.some((c) => !/[\p{L}\p{N}\s]/u.test(c)) },
    { label: 'Без пробелов', ok: password.length > 0 && !/\s/.test(password) },
  ]
}

export function isStaffPasswordValid(password: string): boolean {
  return staffPasswordChecks(password).every((c) => c.ok)
}

export function PasswordRequirements({ password, confirm }: { password: string; confirm?: string }) {
  const checks = staffPasswordChecks(password)
  if (confirm !== undefined) {
    checks.push({ label: 'Пароли совпадают', ok: password.length > 0 && password === confirm })
  }
  return (
    <ul className="staff-pw-reqs">
      {checks.map((c) => (
        <li key={c.label} className={c.ok ? 'is-ok' : ''}>
          <Icon name={c.ok ? 'check_circle' : 'radio_button_unchecked'} size={16} filled={c.ok} />
          {c.label}
        </li>
      ))}
      <li className="staff-pw-reqs__note">Пароль нужно менять не реже одного раза в 3 месяца.</li>
    </ul>
  )
}
