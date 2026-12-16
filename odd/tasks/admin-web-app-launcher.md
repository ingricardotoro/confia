Objective: replace the admin-web left sidebar with an Odoo-inspired shell: a home launcher with module icons and, inside each module, a horizontal top bar whose items open dropdown submenus on hover.
Branch: feat/admin-web-app-launcher (from main 7baa54a3+). Delivery: ask-on-risk (chain strategy asked before the first PR). Runners: Vitest (`pnpm --filter <pkg> test`), Playwright e2e, eslint, tsc, dependency-cruiser.
Design source of truth: docs/cortes/admin-web-app-launcher.md (sections 2-10; owner decisions in section 11).

## Specs

- S1. Home launcher: "un dashboard inicial con iconos de los mudulos mas globales". Five modules exactly as in the design note section 2 (Comunidad educativa, Cargos, Caja y pagos, Becas y descuentos, Configuración), lucide icons, a module shows only when the user can see at least one of its entries; a module opens its first visible entry. Permissions and routes unchanged.
- S2. Module top bar: "dentro de cada modulo tiene un menu horizontal en la parte superior, y si en ellos hay submenus se despliegan al pasar el mouse sobre ellos". Items and dropdowns as in section 2; hover intent, keyboard, touch, focus and aria as in section 5 (disclosure navigation pattern, nav landmark "Navegación principal" with link "Inicio" kept); narrow screens as in section 4.3; user menu and sign-out kept.
- S3. Styles: "si puedes encontrar los estilos de odoo en alguna de sus ultimas version seria excelente, talvez con un poco de cambio en su primary color". Owner chose primary C `#574D8F`; tokens as in section 8 (scale 8.3, module bar and launcher tokens 8.4, chart-4 moved, sidebar tokens retired), light and dark, AA contrast proven by the token tests. No Odoo logo, icons or name in the UI.
- S4. Quality gates stay green: AA (axe gates), lint (VISUAL_LITERAL, no Topbar/Sidebar identifiers), typecheck, dependency-cruiser, unit and e2e tests updated to the new shell, docs updated (appended dated notes on pinned docs) as in section 10.

## Tasks

- [ ] T1 (S3, S2 base) tokens + packages/ui: primary scale, module-bar/launcher tokens, dark values, chart-4, contrast/parity tests; NavigationMenu (hover-intent disclosure), IconTile, Button `inverse` variant with tests and stories. Route: delegated (context backstop).
- [ ] T2 (S1, S2) admin-web shell: module map, launcher home, module bar container/presentation, narrow-screen behavior, sidebar removal (components, hooks, sidebar tokens), unit tests. Route: delegated (context backstop).
- [ ] T3 (S4) e2e helpers and specs, a11y route matrix, docs notes (ui-ux 00/04/07 appended notes, pinned digests updated), full checks. Route: delegated (context backstop).

## Log

- L1 (2026-12-15): owner: "deseo que creemos una rama nueva para intentar un nuevo diseño de interface visual, veo muchas opciones en el menu lateral, me gustaria tener una interface basada en odoo, en el cual tiene un dashboard inicial con iconos de los mudulos mas globales, y luego dentro de cada modulo tiene un menu horizontal en la parte superior, y si en ellos hay submenus se despliegan al pasar el mouse sobre ellos.  si puedes encontrar los estilos de odoo en alguna de sus ultimas version seria excelente, talvez con un poco de cambio en su primary color"
- L2 (2026-12-15): owner: "si tienes un agente de ui-ux puedes apoyarte en el". Owner chose "Panel real (Recomendado)" over the prototype. Odoo 18/19 values researched from odoo/odoo SCSS (community #71639e, enterprise #714B67, navbar 46px; LGPL-3 web client; logo and icons are trademarks). confia-uiux-designer wrote the design note.
- L3 (2026-12-15): owner chose primary "C. Índigo #574D8F" (white contrast 7.33:1, verified) and approved the five modules ("Sí, así está bien"). Parent recomputed the scale and module-bar tokens for C and recorded them in the design note 8.3, 8.4 and 11.
