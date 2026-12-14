/**
 * Пути разделов админ-панели. Панель смонтирована только на staff-хосте от корня (`/users`, `/deals/…`);
 * на app-хосте `/app/admin/*` закрыт, поэтому отдельной ветки для него нет.
 */
export function adminPath(path = ''): string {
  if (!path) return '/'
  return path.startsWith('/') ? path : `/${path}`
}

/** `/app/admin/users/42?x=1` → `/users/42?x=1` (старые закладки и ссылки из писем). */
export function legacyAdminToStaffPath(pathname: string, search = ''): string {
  const rest = pathname.replace(/^\/app\/admin\/?/, '')
  return `${adminPath(rest)}${search}`
}
