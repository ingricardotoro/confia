import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { manualChargeRecord, manualChargeRequest, paymentConcept, paymentConceptPage, problem, studentCharge, studentChargePage } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderCharges } from "../../test/render-charges.tsx";

// The request of a manual charge from the charges of a student, over the real route, the real query layer and the real transport: the action only for
// whoever holds charges:create, the form validated before anything is sent, the Idempotency-Key of the person's intent (the same on a retry, a new one
// when what is sent changed), the refusals of the server told in the form, and the pending request the server computed shown at the end.
installMswServer();

const STUDENT_ID = "00000000-0000-4000-8000-000000005001";
const LIST = `/api/v1/charges/students/${STUDENT_ID}/charges`;
const REQUESTS = "/api/v1/charges/manual-charge-requests";
const CONCEPT = paymentConcept({ id: "00000000-0000-4000-8000-000000007001", code: "CARNE", name: "Reposición de carné", isActive: true });
const INACTIVE = paymentConcept({ id: "00000000-0000-4000-8000-000000007002", code: "VIEJO", name: "Concepto antiguo", isActive: false });
const TIMEOUT = { timeout: 10_000 };
const REASON = "El estudiante perdió su carné y necesita uno nuevo";
const posts = () => requests().filter((sent) => sent.method === "POST" && sent.path === REQUESTS);

async function openAs(permissions?: readonly string[]) {
  route("get", LIST, studentChargePage([studentCharge()]));
  route("get", "/api/v1/catalog/payment-concepts", paymentConceptPage([CONCEPT, INACTIVE]));
  const rendered = renderCharges(`/charges/student-charges?studentId=${STUDENT_ID}`, permissions === undefined ? {} : { permissions });
  const table = await screen.findByRole("table", { name: "Cargos del estudiante" }, TIMEOUT);
  await waitFor(() => {
    expect(table).not.toHaveAttribute("aria-busy");
  }, TIMEOUT);
  return rendered;
}

async function fill(user: ReturnType<typeof userEvent.setup>, dialog: HTMLElement, override: { amount?: string; reason?: string } = {}) {
  await user.selectOptions(within(dialog).getByLabelText(/^Concepto/), "Reposición de carné");
  await user.type(within(dialog).getByLabelText(/^Monto base/), override.amount ?? "500.00");
  await user.type(within(dialog).getByLabelText(/^Mes del cargo/), "2027-02-01");
  await user.type(within(dialog).getByLabelText(/^Vence/), "2027-02-10");
  await user.click(within(dialog).getByLabelText(/^Motivo/));
  await user.paste(override.reason ?? REASON);
}

async function openForm(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole("button", { name: "Solicitar cargo manual" }));
  return screen.findByRole("dialog", { name: "Solicitar cargo manual" }, TIMEOUT);
}

describe("the action to request a manual charge", () => {
  it("is drawn for a role with charges:create, and not for one that only reads or only voids", async () => {
    await openAs(["charges:read", "charges:void"]);

    expect(screen.queryByRole("button", { name: "Solicitar cargo manual" })).not.toBeInTheDocument();
  });

  it("is not drawn while no student is chosen", async () => {
    renderCharges("/charges/student-charges");

    expect(await screen.findByText("Elija un estudiante", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Solicitar cargo manual" })).not.toBeInTheDocument();
  });

  it("offers only the active concepts of the catalog", async () => {
    const user = userEvent.setup();
    await openAs();

    const dialog = await openForm(user);

    const options = within(within(dialog).getByLabelText(/^Concepto/)).getAllByRole("option").map((option) => option.textContent);
    expect(options).toEqual(["Elija una opción", "Reposición de carné"]);
  });
});

describe("the form of a manual charge", () => {
  it("sends nothing and names every field that does not hold, in a summary, when the form is empty", async () => {
    const user = userEvent.setup();
    await openAs();
    const dialog = await openForm(user);

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    expect((await within(dialog).findAllByText("Este dato es obligatorio.", {}, TIMEOUT)).length).toBeGreaterThan(1);
    expect(within(dialog).getByLabelText(/^Monto base/)).toBeInvalid();
    expect(within(dialog).getByLabelText(/^Motivo/)).toBeInvalid();
    expect(posts()).toHaveLength(0);
  });

  it("refuses a zero amount and a reason that is too short before sending", async () => {
    const user = userEvent.setup();
    await openAs();
    const dialog = await openForm(user);
    await fill(user, dialog, { amount: "0.00", reason: "corto" });

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    expect((await within(dialog).findAllByText("El importe debe ser mayor que cero.", {}, TIMEOUT)).length).toBeGreaterThan(0);
    expect(within(dialog).getAllByText(/Escriba de 20 a 500 caracteres/).length).toBeGreaterThan(0);
    expect(posts()).toHaveLength(0);
  });

  it("sends the body with the amount as text, the Idempotency-Key, and then shows the pending request with the tax and the total the server computed", async () => {
    const user = userEvent.setup();
    await openAs();
    route("post", REQUESTS, manualChargeRecord(manualChargeRequest({ studentId: STUDENT_ID, studentCode: "E-000001" }), 201));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    const done = await screen.findByRole("dialog", { name: "Solicitud enviada" }, TIMEOUT);
    expect(within(done).getByText("575.00 lempiras hondureños")).toBeInTheDocument();
    expect(within(done).getByText("75.00 lempiras hondureños")).toBeInTheDocument();
    expect(posts()).toHaveLength(1);
    expect(JSON.parse(posts()[0]?.body ?? "{}")).toEqual({
      studentId: STUDENT_ID,
      paymentConceptId: CONCEPT.id,
      periodStart: "2027-02-01",
      dueOn: "2027-02-10",
      amount: { amount: "500.00", currency: "HNL" },
      reason: REASON,
    });
    expect(posts()[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
  });

  it("sends the same Idempotency-Key again when the answer never arrived, and a new one when what is sent changed", async () => {
    const user = userEvent.setup();
    await openAs();
    route("post", REQUESTS, "network-error", "network-error", manualChargeRecord(manualChargeRequest(), 201));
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
    await user.clear(within(dialog).getByLabelText(/^Monto base/));
    await user.type(within(dialog).getByLabelText(/^Monto base/), "600.00");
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
    route("post", REQUESTS, problem("validation-failed", 400, { errors: [{ field: "amount.amount", reason: "pattern" }, { field: "dueOn", reason: "invalid" }] }));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await user.click(within(dialog).getByRole("button", { name: "Enviar solicitud" }));

    await waitFor(() => {
      expect(within(dialog).getByLabelText(/^Monto base/)).toBeInvalid();
    }, TIMEOUT);
    expect(within(dialog).getAllByText(/con punto decimal y hasta dos decimales, por ejemplo 1500.00/).length).toBeGreaterThan(0);
    expect(within(dialog).getByLabelText(/^Vence/)).toBeInvalid();
  });

  it.each([
    ["student-not-enrolled", 409, /no tiene matrícula/],
    ["manual-charge-tax-unavailable", 409, /No se pudo calcular el impuesto/],
    ["inactive-reference", 409, /Uno de los datos relacionados está inactivo/],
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
    expect(within(dialog).getByLabelText(/^Monto base/)).toHaveValue("500.00");
  });
});
