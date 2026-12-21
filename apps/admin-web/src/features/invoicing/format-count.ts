import { DEFAULT_ADMIN_LANGUAGE } from "../../i18n/resources.ts";

/** A whole count as the server sent it (numbers authorized, assigned, left), with the thousands separator of the language. A plain format: nothing is computed. */
export const formatCount = (count: number, locale: string = DEFAULT_ADMIN_LANGUAGE): string => new Intl.NumberFormat(locale).format(count);
