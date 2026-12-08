import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { adjustmentRecord, adjustmentRequest, problem, studentCharge, studentChargePage } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderCharges } from "../../test/render-charges.tsx";

// The request of an adjustment from the charges of a student, over the real route, the real query layer and the real transport: the action only on a
// charge in force with something outstanding and only for whoever holds charges:create, the form validated before anything is sent (zero, negative, more
// than two decimals, above what is outstanding), the Idempotency-Key of the person's intent (the same on a retry, a new one when what is sent changed), the
// refusals of the server told in the form, the pending request shown at the end, and the focus back on the action that opened the form.
installMswServer();

const STUDENT_ID = "00000000-0000-4000-8000-000000005001";
const LIST = `/api/v1/charges/students/${STUDENT_ID}/charges`;
const REQUESTS = "/api/v1/charges/adjustment-requests";
const TIMEOUT = { timeout: 10_000 };
const REASON = "Se cobró de más por un error de captura en la caja";
const ACTIVE = studentCharge({
  id: "00000000-0000-4000-8000-00000000d001",
  conceptName: "Matrícula anual",
  periodLabel: "2027-02",
  total: { amount: "1500.00", currency: "HNL" },
  outstanding: { amount: "1500.00", currency: "HNL" },
  adjusted: { amount: "0.00", currency: "HNL" },
});
const VOIDED = studentCharge({
  id: "00000000-0000-4000-8000-00000000d002",
  conceptName: "Mensualidad",
  periodLabel: "2027-03",
  status: "VOIDED",
  outstanding: { amount: "0.00", currency: "HNL" },
  voided: {
    reason: "Cargo generado por error en el período equivocado",
    reversalTransactionId: "00000000-0000-4000-8000-0000000000e1",
    voidId: "00000000-0000-4000-8000-0000000000e2",
    voidedAt: "2026-11-02T15:00:00Z",
  },
});
const PAID = studentCharge({
  id: "00000000-0000-4000-8000-00000000d003",
  conceptName: "Transporte escolar",
  periodLabel: "2027-04",
  paid: { amount: "1150.00", currency: "HNL" },
  outstanding: { amount: "0.00", currency: "HNL" },
  settled: true,
});
const posts = () => requests().filter((sent) => sent.method === "POST" && sent.path === REQUESTS);
const OPEN = { name: /Solicitar ajuste del cargo Matrícula anual de 2027-02/ };

async function openAs(permissions?: readonly string[], rows: unknown[] = [ACTIVE, VOIDED, PAID]) {
  route("get", LIST, studentChargePage(rows));
  const rendered = renderCharges(`/charges/student-charges?studentId=${STUDENT_ID}`, permissions === undefined ? {} : { permissions });
  const table = await screen.findByRole("table", { name: "Cargos del estudiante" }, TIMEOUT);
  await waitFor(() => {
    expect(table).not.toHaveAttribute("aria-busy");
  }, TIMEOUT);
  return rendered;
}

async function openForm(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole("button", OPEN));
  return screen.findByRole("dialog", { name: "Solicitar ajuste" }, TIMEOUT);
}

async function fill(user: ReturnType<typeof userEvent.setup>, dialog: HTMLElement, override: { amount?: string; reason?: string } = {}) {
  await user.type(within(dialog).getByLabelText(/^Monto del ajuste/), override.amount ?? "100.00");
  await user.click(within(dialog).getByLabelText(/^Motivo/));
  await user.paste(override.reason ?? REASON);
}

describe("the action to request an adjustment", () => {
  it("is drawn on a charge in force with something outstanding, and on no other", async () => {
    await openAs();

    expect(screen.getAllByRole("button", { name: /Solicitar ajuste del cargo/ })).toHaveLength(1);
    expect(screen.getByRole("button", OPEN)).toBeInTheDocument();
  });

  it("is not drawn for a role that only reads or only voids, though the void stays", async () => {
    await openAs(["charges:read", "charges:void"]);

    expect(screen.queryByRole("button", { name: /Solicitar ajuste/ })).not.toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: /Anular/ }).length).toBeGreaterThan(0);
  });

  it("is drawn for a role that creates charges though it cannot void", async () => {
    await openAs(["charges:read", "charges:create"]);

    expect(screen.getByRole("button", OPEN)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Anular/ })).not.toBeInTheDocument();
  });

  it("shows what the approved adjustments took off each charge, as the server computed it, next to what is still outstanding", async () => {
    await openAs(undefined, [{ ...ACTIVE, adjusted: { amount: "100.00", currency: "HNL" }, outstanding: { amount: "1400.00", currency: "HNL" } }]);

    const row = within(screen.getByRole("row", { name: /Matrícula anual/ }));
    expect(row.getByText("100.00 lempiras hondureños")).toBeInTheDocument();
    expect(row.getByText("1,400.00 lempiras hondureños")).toBeInTheDocument();
  });
});

describe("the form of an adjustment", () => {
  it("names the charge and what is outstanding on it, as the list showed it", async () => {
    const user = userEvent.setup();
    await openAs();

    const dialog = await openForm(user);

    expect(within(dialog).getByText("Cargo: Matrícula anual, 2027-02")).toBeInTheDocument();
    expect(within(dialog).getAllByText("1,500.00 lempiras hondureños").length).toBeGreaterThan(0);
  });

  it("sends nothing and names every field that does not hold when the form is empty", async () => {
    const user = userEvent.setup();
    await openAs();
    const dialog = await openForm(user);

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    expect((await within(dialog).findAllByText("Este dato es obligatorio.", {}, TIMEOUT)).length).toBeGreaterThan(1);
    expect(within(dialog).getByLabelText(/^Monto del ajuste/)).toBeInvalid();
    expect(within(dialog).getByLabelText(/^Motivo/)).toBeInvalid();
    expect(posts()).toHaveLength(0);
  });

  it.each([
    ["0.00", /El importe debe ser mayor que cero/],
    ["-5.00", /El importe debe ser mayor que cero/],
    ["100.123", /con punto decimal y hasta dos decimales/],
    ["1500.01", /El monto no puede ser mayor que lo que aún se debe del cargo/],
  ] as const)("refuses the amount %s before sending", async (amount, text) => {
    const user = userEvent.setup();
    await openAs();
    const dialog = await openForm(user);
    await fill(user, dialog, { amount });

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    expect((await within(dialog).findAllByText(text, {}, TIMEOUT)).length).toBeGreaterThan(0);
    expect(within(dialog).getByLabelText(/^Monto del ajuste/)).toBeInvalid();
    expect(posts()).toHaveLength(0);
  });

  it("refuses a reason that is too short before sending", async () => {
    const user = userEvent.setup();
    await openAs();
    const dialog = await openForm(user);
    await fill(user, dialog, { reason: "corto" });

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    expect((await within(dialog).findAllByText(/Escriba de 20 a 500 caracteres/, {}, TIMEOUT)).length).toBeGreaterThan(0);
    expect(posts()).toHaveLength(0);
  });

  it("takes an amount equal to what is outstanding", async () => {
    const user = userEvent.setup();
    await openAs();
    route("post", REQUESTS, adjustmentRecord(adjustmentRequest({ chargeId: ACTIVE.id, amount: { amount: "1500.00", currency: "HNL" } }), 201));
    const dialog = await openForm(user);
    await fill(user, dialog, { amount: "1500.00" });

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    await screen.findByRole("dialog", { name: "Solicitud enviada" }, TIMEOUT);
    expect(posts()).toHaveLength(1);
  });

  it("sends the body with the amount as text in the currency of the charge and the Idempotency-Key, then shows the pending request and gives the focus back", async () => {
    const user = userEvent.setup();
    await openAs();
    route("post", REQUESTS, adjustmentRecord(adjustmentRequest({ chargeId: ACTIVE.id, studentCode: "E-000001", conceptName: "Matrícula anual" }), 201));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    const done = await screen.findByRole("dialog", { name: "Solicitud enviada" }, TIMEOUT);
    expect(within(done).getByText("100.00 lempiras hondureños")).toBeInTheDocument();
    expect(posts()).toHaveLength(1);
    expect(JSON.parse(posts()[0]?.body ?? "{}")).toEqual({ chargeId: ACTIVE.id, amount: { amount: "100.00", currency: "HNL" }, reason: REASON });
    expect(posts()[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await user.click(within(done).getByRole("button", { name: "Listo" }));
    await waitFor(() => {
      expect(screen.getByRole("button", OPEN)).toHaveFocus();
    }, TIMEOUT);
  });

  it("gives the focus back to the action when the form is closed without sending", async () => {
    const user = userEvent.setup();
    await openAs();
    const dialog = await openForm(user);

    await user.click(within(dialog).getByRole("button", { name: "Cancelar" }));

    await waitFor(() => {
      expect(screen.getByRole("button", OPEN)).toHaveFocus();
    }, TIMEOUT);
    expect(posts()).toHaveLength(0);
  });

  it("sends the same Idempotency-Key again when the answer never arrived, and a new one when what is sent changed", async () => {
    const user = userEvent.setup();
    await openAs();
    route("post", REQUESTS, "network-error", "network-error", adjustmentRecord(adjustmentRequest({ chargeId: ACTIVE.id }), 201));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));
    await waitFor(() => {
      expect(posts()).toHaveLength(1);
    }, TIMEOUT);
    await user.click(await within(dialog).findByRole("button", { name: "Enviar solicitud" }, TIMEOUT));
    await waitFor(() => {
      expect(posts()).toHaveLength(2);
    }, TIMEOUT);
    await user.clear(within(dialog).getByLabelText(/^Monto del ajuste/));
    await user.type(within(dialog).getByLabelText(/^Monto del ajuste/), "200.00");
    await user.click(await within(dialog).findByRole("button", { name: "Enviar solicitud" }, TIMEOUT));
    await waitFor(() => {
      expect(posts()).toHaveLength(3);
    }, TIMEOUT);

    const keys = posts().map((sent) => sent.headers.get("Idempotency-Key"));
    expect(keys[1]).toBe(keys[0]);
    expect(keys[2]).not.toBe(keys[0]);
  });

  it("puts the field errors of a 400 on their fields, with the nested amount on the amount", async () => {
    const user = userEvent.setup();
    await openAs();
    route("post", REQUESTS, problem("validation-failed", 400, { errors: [{ field: "amount.amount", reason: "pattern" }, { field: "reason", reason: "size" }] }));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    await waitFor(() => {
      expect(within(dialog).getByLabelText(/^Monto del ajuste/)).toBeInvalid();
    }, TIMEOUT);
    expect(within(dialog).getByLabelText(/^Motivo/)).toBeInvalid();
  });

  it.each([
    ["adjustment-exceeds-balance", 409, /es mayor que lo que aún se debe del cargo/],
    ["charge-not-adjustable", 409, /está anulado y no debe nada/],
    ["forbidden", 403, /permiso/i],
  ] as const)("tells a %s refusal as a message of the form and keeps what was typed", async (code, status, text) => {
    const user = userEvent.setup();
    await openAs();
    route("post", REQUESTS, problem(code, status, { traceId: "01J8Z4K2QF9P0X" }));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    expect((await within(dialog).findAllByText(text, {}, TIMEOUT)).length).toBeGreaterThan(0);
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    expect(within(dialog).getByLabelText(/^Monto del ajuste/)).toHaveValue("100.00");
  });

  it("reads the charges again when the server says what is outstanding is not what the list showed", async () => {
    const user = userEvent.setup();
    await openAs();
    route("post", REQUESTS, problem("adjustment-exceeds-balance", 409));
    const dialog = await openForm(user);
    await fill(user, dialog);
    const readsOfTheList = () => requests().filter((sent) => sent.method === "GET" && sent.path === LIST).length;
    const before = readsOfTheList();

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    await waitFor(() => {
      expect(readsOfTheList()).toBeGreaterThan(before);
    }, TIMEOUT);
  });
});
