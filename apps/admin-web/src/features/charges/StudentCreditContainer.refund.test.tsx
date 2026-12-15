import { screen, waitFor, within, type BoundFunctions, type queries } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import {
  creditApplicationPage,
  creditRefund,
  creditRefundPage,
  creditRefundRecord,
  currencyCredit,
  problem,
  statementRecord,
  student,
  studentCreditRecord,
  studentGuardians,
  studentLink,
  studentStatement,
} from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderCharges } from "../../test/render-charges.tsx";

// The refund of credit to a guardian below the statement, over the real route, the real query layer and the real transport: the refunds of the student are read a
// page at a time in the server and the page is in the address; the action to request exists only for who holds payments:void; the guardians are the current links
// of the student; the request carries an Idempotency-Key that survives an unknown outcome and is renewed after a refusal; Approve and Reject exist only for who
// holds payments:approve and did not make the request; Cancel for who holds payments:approve on an approved one; "Mark as delivered" for the cashier (cash) or
// whoever registers payments (transfer); every refusal of the server has its text; and everything derived is read again once the server confirms.
installMswServer();

const ANA = student({ id: "00000000-0000-4000-8000-000000005001", firstName: "Ana", lastName: "Aguilar", studentCode: "E-000001" });
const GUARDIAN = "00000000-0000-4000-8000-000000006001";
const ME = "00000000-0000-4000-8000-0000000000a1";
const OTHER = "00000000-0000-4000-8000-0000000000c9";
const STATEMENT = `/api/v1/charges/students/${ANA.id}/statement`;
const CREDIT = "/api/v1/payments/credit";
const APPLICATIONS = "/api/v1/payments/credit-applications";
const SIBLINGS = "/api/v1/payments/credit-transfers/siblings";
const TRANSFERS = "/api/v1/payments/credit-transfers";
const REFUNDS = "/api/v1/payments/credit-refunds";
const GUARDIANS = `/api/v1/students/${ANA.id}/guardians`;
const PENDING = creditRefund({ requestedBy: OTHER });
const APPROVED = creditRefund({ id: "00000000-0000-4000-8000-000000b00002", status: "APPROVED", requestedBy: OTHER });
const WRITE = (action: string, id = PENDING.id) => `${REFUNDS}/${id}/${action}`;
const TIMEOUT = { timeout: 10_000 };
const READER = ["charges:read", "payments:read"];
const REQUESTER = [...READER, "payments:void"];
const DECIDER = [...READER, "payments:approve"];
const REASON = "La familia pidió que se devuelva el saldo a favor.";
const sent = (method: string, path: string) => requests().filter((entry) => entry.method === method.toUpperCase() && entry.path === path);

function serve(options: { readonly refunds?: ReturnType<typeof creditRefundPage> } = {}): void {
  route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
  route("get", CREDIT, studentCreditRecord([currencyCredit()], ANA.id));
  route("get", APPLICATIONS, creditApplicationPage([]));
  route("get", SIBLINGS, { status: 200, body: { studentId: ANA.id, siblings: [] }, contentType: "application/json" });
  route("get", TRANSFERS, { status: 200, body: { items: [], page: 0, size: 10, total: 0 }, contentType: "application/json" });
  route("get", REFUNDS, options.refunds ?? creditRefundPage([PENDING]));
  route("get", GUARDIANS, studentGuardians([studentLink({ guardianId: GUARDIAN, guardianFirstName: "Rosa", guardianLastName: "Mejía", guardianCode: "P-000001" })]));
}

const at = (path = `/charges/statement?studentId=${ANA.id}`): string => path;

async function openRequest(permissions: readonly string[] = REQUESTER) {
  const user = userEvent.setup();
  const view = renderCharges(at(), { permissions, accountId: ME });
  await user.click(await screen.findByRole("button", { name: /Reembolsar el saldo a favor en/ }, TIMEOUT));
  return { user, view, dialog: within(await screen.findByRole("dialog", { name: "Reembolsar saldo a favor" })) };
}

async function fillRequest(
  user: ReturnType<typeof userEvent.setup>,
  dialog: BoundFunctions<typeof queries>,
  values: { guardian?: boolean; method?: string; amount?: string; reason?: string } = {},
) {
  if (values.guardian !== false) await user.selectOptions(await dialog.findByLabelText(/Encargado que recibe/, {}, TIMEOUT), GUARDIAN);
  await user.selectOptions(dialog.getByLabelText(/Medio de entrega/), values.method ?? "CASH");
  await user.type(dialog.getByLabelText(/Monto a reembolsar/), values.amount ?? "300.00");
  await user.type(dialog.getByLabelText(/^Motivo/), values.reason ?? REASON);
}

describe("the refunds on the statement", () => {
  it("reads the refunds of the student of the address a page of ten at a time, and shows what the server sent", async () => {
    serve();
    renderCharges(at(), { permissions: READER, accountId: ME });

    expect(await screen.findByText("Pendiente de aprobación", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Reembolsos del saldo a favor" })).toBeInTheDocument();
    expect(screen.getAllByText("Efectivo").length).toBeGreaterThan(0);
    const query = new URLSearchParams(sent("get", REFUNDS)[0]?.search);
    expect(query.get("studentId")).toBe(ANA.id);
    expect(query.get("page")).toBe("0");
    expect(query.get("size")).toBe("10");
  });

  it("tells the state of each refund in words and what became of it", async () => {
    serve({
      refunds: creditRefundPage([
        creditRefund({
          id: "00000000-0000-4000-8000-000000b00003",
          status: "REJECTED",
          decision: { kind: "REJECTED", decidedAt: "2026-11-01T13:00:00Z", decidedBy: OTHER, reason: "No hay saldo suficiente en el cierre." },
        }),
        creditRefund({
          id: "00000000-0000-4000-8000-000000b00004",
          status: "CANCELLED",
          cancellation: { cancelledAt: "2026-11-01T13:00:00Z", cancelledBy: OTHER, reason: "La familia ya no necesita el reembolso." },
        }),
        creditRefund({
          id: "00000000-0000-4000-8000-000000b00005",
          status: "DELIVERED",
          method: "BANK_TRANSFER",
          delivery: {
            deliveredAt: "2026-11-02T13:00:00Z",
            deliveredBy: OTHER,
            ledgerTransactionId: "00000000-0000-4000-8000-000000c00001",
            bankName: "Atlántida",
            bankReference: "TRF-001234",
          },
        }),
        creditRefund({ id: "00000000-0000-4000-8000-000000b00006", status: "EXPIRED" }),
        APPROVED,
      ]),
    });
    renderCharges(at(), { permissions: READER, accountId: ME });

    expect(await screen.findByText("Rechazado", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/Motivo del rechazo: No hay saldo suficiente en el cierre\./)).toBeInTheDocument();
    expect(screen.getByText("Cancelado")).toBeInTheDocument();
    expect(screen.getByText(/Motivo de la cancelación: La familia ya no necesita el reembolso\./)).toBeInTheDocument();
    expect(screen.getByText("Entregado")).toBeInTheDocument();
    expect(screen.getByText(/Banco Atlántida, referencia TRF-001234/)).toBeInTheDocument();
    expect(screen.getByText("Vencido")).toBeInTheDocument();
    expect(screen.getByText("Aprobado, falta entregar")).toBeInTheDocument();
  });

  it("pages in the server and keeps the page in the address", async () => {
    const user = userEvent.setup();
    serve();
    route("get", REFUNDS, creditRefundPage([PENDING], { total: 25 }), creditRefundPage([PENDING], { page: 1, total: 25 }));
    const view = renderCharges(at(), { permissions: READER, accountId: ME });

    const pages = await screen.findByRole("navigation", { name: "Páginas de los reembolsos" }, TIMEOUT);
    await user.click(within(pages).getByRole("button", { name: /Siguiente/ }));

    await waitFor(() => {
      expect(sent("get", REFUNDS)).toHaveLength(2);
    }, TIMEOUT);
    expect(new URLSearchParams(sent("get", REFUNDS)[1]?.search).get("page")).toBe("1");
    expect(view.router.state.location.searchStr).toContain("refundPage=2");
  });

  it("opens at the page of the address, counted from zero for the server", async () => {
    serve({ refunds: creditRefundPage([PENDING], { page: 2, total: 25 }) });
    renderCharges(at(`/charges/statement?studentId=${ANA.id}&refundPage=3`), { permissions: READER, accountId: ME });

    await screen.findByText("Pendiente de aprobación", {}, TIMEOUT);
    expect(new URLSearchParams(sent("get", REFUNDS)[0]?.search).get("page")).toBe("2");
  });

  it("says in words that there are no refunds, and tells a failed read with the trace id and a retry that reads again", async () => {
    const user = userEvent.setup();
    serve({ refunds: creditRefundPage([]) });
    const empty = renderCharges(at(), { permissions: READER, accountId: ME });
    expect(await screen.findByText("Todavía no hay reembolsos", {}, TIMEOUT)).toBeInTheDocument();
    empty.unmount();

    serve();
    route("get", REFUNDS, problem("internal-error", 500, { traceId: "2cf7651916cd" }), creditRefundPage([PENDING]));
    renderCharges(at(), { permissions: READER, accountId: ME });

    expect(await screen.findByText("No se pudieron cargar los reembolsos", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/2cf7651916cd/)).toBeInTheDocument();
    await user.click(screen.getAllByRole("button", { name: /Reintentar/ }).at(-1) as HTMLElement);
    expect(await screen.findByText("Pendiente de aprobación", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("shows nothing of the refunds, and asks nothing for them, to a person who cannot read payments", async () => {
    route("get", STATEMENT, statementRecord(studentStatement({ studentId: ANA.id })));
    renderCharges(at(), { permissions: ["charges:read"], accountId: ME });

    await screen.findByRole("row", { name: /Colegiatura/ }, TIMEOUT);
    expect(screen.queryByRole("heading", { name: "Reembolsos del saldo a favor" })).not.toBeInTheDocument();
    expect(sent("get", REFUNDS)).toHaveLength(0);
  });
});

describe("the request of a refund", () => {
  it("draws no action without payments:void, and never asks for the guardians", async () => {
    serve();
    renderCharges(at(), { permissions: READER, accountId: ME });

    expect(await screen.findByText("Saldo a favor disponible", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Reembolsar el saldo a favor/ })).not.toBeInTheDocument();
    expect(sent("get", GUARDIANS)).toHaveLength(0);
  });

  it("restates the credit, offers the current guardians and the two methods, then requests with the Idempotency-Key and reads the refunds again, announcing the success", async () => {
    serve();
    route("post", REFUNDS, creditRefundRecord(creditRefund({ requestedBy: ME })));
    const { user, dialog } = await openRequest();

    expect(dialog.getByText("Saldo a favor disponible")).toBeInTheDocument();
    expect(await dialog.findByRole("option", { name: "Rosa Mejía (P-000001)" }, TIMEOUT)).toBeInTheDocument();
    expect(dialog.getByRole("option", { name: "Efectivo" })).toBeInTheDocument();
    expect(dialog.getByRole("option", { name: "Transferencia bancaria" })).toBeInTheDocument();
    await fillRequest(user, dialog, { method: "BANK_TRANSFER", reason: `  ${REASON}  ` });
    expect(sent("post", REFUNDS)).toHaveLength(0);
    await user.click(dialog.getByRole("button", { name: "Solicitar reembolso" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", REFUNDS);
    expect(post).toHaveLength(1);
    expect(JSON.parse(post[0]?.body ?? "{}")).toEqual({
      studentId: ANA.id,
      guardianId: GUARDIAN,
      method: "BANK_TRANSFER",
      amount: { amount: "300.00", currency: "HNL" },
      reason: REASON,
    });
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", REFUNDS)).toHaveLength(2);
    }, TIMEOUT);
    expect(await screen.findByText(/La solicitud de reembolso quedó pendiente de aprobación/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("tells a failed read of the guardians with a retry that reads again", async () => {
    const user = userEvent.setup();
    serve();
    route("get", GUARDIANS, problem("forbidden", 403), studentGuardians([studentLink({ guardianId: GUARDIAN })]));
    renderCharges(at(), { permissions: REQUESTER, accountId: ME });
    await user.click(await screen.findByRole("button", { name: /Reembolsar el saldo a favor en/ }, TIMEOUT));
    const dialog = within(await screen.findByRole("dialog", { name: "Reembolsar saldo a favor" }));

    expect(await dialog.findByText(/No se pudieron cargar los encargados del estudiante/, {}, TIMEOUT)).toBeInTheDocument();
    expect(dialog.getByText(/No tiene permiso/)).toBeInTheDocument();
    await user.click(dialog.getByRole("button", { name: "Reintentar" }));
    expect(await dialog.findByLabelText(/Encargado que recibe/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("says there is nobody to give the money back to when the student has no current guardian", async () => {
    serve();
    route("get", GUARDIANS, studentGuardians([]));
    const { dialog } = await openRequest();

    expect(await dialog.findByText(/no tiene encargados vigentes/, {}, TIMEOUT)).toBeInTheDocument();
    expect(dialog.queryByLabelText(/Encargado que recibe/)).not.toBeInTheDocument();
  });

  it("asks nothing of the server while the guardian, the method, the amount or the reason is missing or does not hold", async () => {
    serve();
    const { user, dialog } = await openRequest();
    await dialog.findByLabelText(/Encargado que recibe/, {}, TIMEOUT);

    await user.click(dialog.getByRole("button", { name: "Solicitar reembolso" }));
    expect((await dialog.findAllByText("Este dato es obligatorio.")).length).toBeGreaterThan(0);
    await fillRequest(user, dialog, { amount: "12.345", reason: "corto" });
    await user.click(dialog.getByRole("button", { name: "Solicitar reembolso" }));

    await waitFor(() => {
      expect(dialog.getAllByText(/Escriba|entre 20 y 500|dígitos/).length).toBeGreaterThan(0);
    }, TIMEOUT);
    expect(sent("post", REFUNDS)).toHaveLength(0);
  });

  it("repeats the same Idempotency-Key after an unknown outcome and renews it after a definite refusal", async () => {
    serve();
    route("post", REFUNDS, "network-error", problem("refund-exceeds-available", 422, { traceId: "01J8Z4K2QF9P0X" }), creditRefundRecord(creditRefund({ requestedBy: ME })));
    const { user, dialog } = await openRequest();
    await fillRequest(user, dialog);
    const submit = () => user.click(dialog.getByRole("button", { name: "Solicitar reembolso" }));

    await submit();
    await waitFor(() => {
      expect(sent("post", REFUNDS)).toHaveLength(1);
      expect(dialog.getByRole("button", { name: "Solicitar reembolso" })).toBeEnabled();
    }, TIMEOUT);
    await submit();
    expect(await dialog.findByText(/El monto es mayor que el saldo a favor disponible/, {}, TIMEOUT)).toBeInTheDocument();
    expect(dialog.getByText(/01J8Z4K2QF9P0X/)).toBeInTheDocument();
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Solicitar reembolso" })).toBeEnabled();
    }, TIMEOUT);
    await submit();

    await waitFor(() => {
      expect(sent("post", REFUNDS)).toHaveLength(3);
    }, TIMEOUT);
    const [first, second, third] = sent("post", REFUNDS).map((entry) => entry.headers.get("Idempotency-Key"));
    expect(second).toBe(first);
    expect(third).not.toBe(first);
  });

  it.each([
    ["not-a-guardian-of-student", 422, /no es un encargado vigente del estudiante/],
    ["idempotency-payload-mismatch", 422, /ya se había usado para otra solicitud distinta/],
    ["forbidden", 403, /No tiene permiso/],
  ] as const)("tells the refusal %s of the server in the dialog, with its own text", async (code, status, text) => {
    serve();
    route("post", REFUNDS, problem(code, status));
    const { user, dialog } = await openRequest();
    await fillRequest(user, dialog);

    await user.click(dialog.getByRole("button", { name: "Solicitar reembolso" }));

    expect(await dialog.findByText(text, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("puts the errors of a 400 under the fields they name", async () => {
    serve();
    route("post", REFUNDS, problem("validation-failed", 400, { errors: [{ field: "amount.amount", reason: "pattern" }] }));
    const { user, dialog } = await openRequest();
    await fillRequest(user, dialog);

    await user.click(dialog.getByRole("button", { name: "Solicitar reembolso" }));

    expect(await dialog.findByRole("link", { name: /Escriba el importe con punto decimal/ }, TIMEOUT)).toHaveAttribute("href", "#credit-refund-amount");
  });

  it("cannot be dismissed while the request is being sent", async () => {
    serve();
    route("post", REFUNDS, creditRefundRecord(creditRefund({ requestedBy: ME })));
    const { user, dialog } = await openRequest();
    await fillRequest(user, dialog);

    const submit = user.click(dialog.getByRole("button", { name: "Solicitar reembolso" }));
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Cancelar" })).toBeDisabled();
    }, TIMEOUT);
    await submit;
  });
});

describe("the decision on a request to refund", () => {
  async function openAction(name: RegExp, permissions: readonly string[] = DECIDER) {
    const user = userEvent.setup();
    const view = renderCharges(at(), { permissions, accountId: ME });
    await user.click(await screen.findByRole("button", { name }, TIMEOUT));
    return { user, view };
  }
  const approveName = /Aprobar el reembolso de E-000001/;
  const rejectName = /Rechazar el reembolso de E-000001/;

  it("offers Approve and Reject only to who holds payments:approve and did not make the request", async () => {
    serve({ refunds: creditRefundPage([PENDING, creditRefund({ id: "00000000-0000-4000-8000-000000b00007", requestedBy: ME })]) });
    renderCharges(at(), { permissions: DECIDER, accountId: ME });

    await screen.findAllByText("Pendiente de aprobación", {}, TIMEOUT);
    expect(screen.getAllByRole("button", { name: approveName })).toHaveLength(1);
    expect(screen.getAllByRole("button", { name: rejectName })).toHaveLength(1);
  });

  it("offers neither without payments:approve", async () => {
    serve();
    renderCharges(at(), { permissions: REQUESTER, accountId: ME });

    await screen.findByText("Pendiente de aprobación", {}, TIMEOUT);
    expect(screen.queryByRole("button", { name: /Aprobar el reembolso/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Rechazar el reembolso/ })).not.toBeInTheDocument();
  });

  it("offers neither on a request already decided or expired", async () => {
    serve({ refunds: creditRefundPage([APPROVED, creditRefund({ id: "00000000-0000-4000-8000-000000b00003", status: "EXPIRED", requestedBy: OTHER })]) });
    renderCharges(at(), { permissions: DECIDER, accountId: ME });

    await screen.findByText("Vencido", {}, TIMEOUT);
    expect(screen.queryByRole("button", { name: /Aprobar el reembolso/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Rechazar el reembolso/ })).not.toBeInTheDocument();
  });

  it("approves with the Idempotency-Key and no body, then reads again the credit and the refunds and announces the success", async () => {
    serve();
    route("post", WRITE("approve"), creditRefundRecord(creditRefund({ status: "APPROVED", requestedBy: OTHER }), 200));
    const { user } = await openAction(approveName);

    const dialog = within(await screen.findByRole("dialog", { name: "Aprobar el reembolso" }));
    expect(dialog.getAllByText(/300\.00/).length).toBeGreaterThan(0);
    expect(dialog.getByText("Efectivo")).toBeInTheDocument();
    await user.click(dialog.getByRole("button", { name: "Aprobar reembolso" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", WRITE("approve"));
    expect(post).toHaveLength(1);
    expect(post[0]?.body).toBe("");
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", CREDIT)).toHaveLength(2);
      expect(sent("get", REFUNDS)).toHaveLength(2);
    }, TIMEOUT);
    expect(await screen.findByText(/El reembolso quedó aprobado y el monto reservado/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("repeats the same Idempotency-Key of an approval after an unknown outcome and renews it after a definite refusal", async () => {
    serve();
    route("post", WRITE("approve"), "network-error", problem("refund-exceeds-available", 422), creditRefundRecord(creditRefund({ status: "APPROVED", requestedBy: OTHER }), 200));
    const { user } = await openAction(approveName);
    const dialog = within(await screen.findByRole("dialog", { name: "Aprobar el reembolso" }));
    const submit = () => user.click(dialog.getByRole("button", { name: "Aprobar reembolso" }));

    await submit();
    await waitFor(() => {
      expect(sent("post", WRITE("approve"))).toHaveLength(1);
      expect(dialog.getByRole("button", { name: "Aprobar reembolso" })).toBeEnabled();
    }, TIMEOUT);
    await submit();
    expect(await dialog.findByText(/El monto es mayor que el saldo a favor disponible/, {}, TIMEOUT)).toBeInTheDocument();
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Aprobar reembolso" })).toBeEnabled();
    }, TIMEOUT);
    await submit();

    await waitFor(() => {
      expect(sent("post", WRITE("approve"))).toHaveLength(3);
    }, TIMEOUT);
    const [first, second, third] = sent("post", WRITE("approve")).map((entry) => entry.headers.get("Idempotency-Key"));
    expect(second).toBe(first);
    expect(third).not.toBe(first);
  });

  it.each([
    ["self-approval-forbidden", 403, /Quien solicitó el reembolso no puede aprobarlo ni rechazarlo/],
    ["approval-expired", 409, /venció sin que nadie la decidiera/],
    ["credit-refund-already-decided", 409, /ya había sido decidida, cancelada o entregada/],
    ["refund-exceeds-available", 422, /El monto es mayor que el saldo a favor disponible/],
    ["not-a-guardian-of-student", 422, /no es un encargado vigente del estudiante/],
  ] as const)("tells the refusal %s of an approval in the dialog and reads the screen again when it is stale", async (code, status, text) => {
    serve();
    route("post", WRITE("approve"), problem(code, status, { traceId: "01J8Z4K2QF9P0X" }));
    const { user } = await openAction(approveName);
    const dialog = within(await screen.findByRole("dialog", { name: "Aprobar el reembolso" }));

    await user.click(dialog.getByRole("button", { name: "Aprobar reembolso" }));

    expect(await dialog.findByText(text, {}, TIMEOUT)).toBeInTheDocument();
    expect(dialog.getByText(/01J8Z4K2QF9P0X/)).toBeInTheDocument();
    if (code !== "self-approval-forbidden") {
      await waitFor(() => {
        expect(sent("get", REFUNDS).length).toBeGreaterThan(1);
      }, TIMEOUT);
    }
  });

  it("rejects with the reason, sends it with the Idempotency-Key, and reads only the refunds again", async () => {
    serve();
    route("post", WRITE("reject"), creditRefundRecord(creditRefund({ status: "REJECTED", requestedBy: OTHER }), 200));
    const { user } = await openAction(rejectName);
    const dialog = within(await screen.findByRole("dialog", { name: "Rechazar el reembolso" }));

    await user.click(dialog.getByRole("button", { name: "Rechazar reembolso" }));
    expect((await dialog.findAllByText(/Este dato es obligatorio|entre 20 y 500/)).length).toBeGreaterThan(0);
    expect(sent("post", WRITE("reject"))).toHaveLength(0);
    await user.type(dialog.getByLabelText(/Motivo del rechazo/), `  ${REASON}  `);
    await user.click(dialog.getByRole("button", { name: "Rechazar reembolso" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", WRITE("reject"));
    expect(post).toHaveLength(1);
    expect(JSON.parse(post[0]?.body ?? "{}")).toEqual({ reason: REASON });
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", REFUNDS)).toHaveLength(2);
    }, TIMEOUT);
    expect(sent("get", CREDIT)).toHaveLength(1);
    expect(sent("get", STATEMENT)).toHaveLength(1);
    expect(await screen.findByText(/El reembolso quedó rechazado/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("tells the refusal of a rejection in the dialog", async () => {
    serve();
    route("post", WRITE("reject"), problem("self-approval-forbidden", 403));
    const { user } = await openAction(rejectName);
    const dialog = within(await screen.findByRole("dialog", { name: "Rechazar el reembolso" }));
    await user.type(dialog.getByLabelText(/Motivo del rechazo/), REASON);

    await user.click(dialog.getByRole("button", { name: "Rechazar reembolso" }));

    expect(await dialog.findByText(/Quien solicitó el reembolso no puede aprobarlo ni rechazarlo/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("cannot be dismissed while the decision is being sent", async () => {
    serve();
    route("post", WRITE("approve"), creditRefundRecord(creditRefund({ status: "APPROVED", requestedBy: OTHER }), 200));
    const { user } = await openAction(approveName);
    const dialog = within(await screen.findByRole("dialog", { name: "Aprobar el reembolso" }));

    const submit = user.click(dialog.getByRole("button", { name: "Aprobar reembolso" }));
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Cancelar" })).toBeDisabled();
    }, TIMEOUT);
    await submit;
  });
});

describe("the cancellation of an approved refund", () => {
  const cancelName = /Cancelar el reembolso de E-000001/;

  it("offers Cancel on an approved refund to who holds payments:approve, even to who asked for it, and on no other state", async () => {
    serve({
      refunds: creditRefundPage([creditRefund({ id: APPROVED.id, status: "APPROVED", requestedBy: ME }), creditRefund({ id: "00000000-0000-4000-8000-000000b00003", requestedBy: OTHER })]),
    });
    renderCharges(at(), { permissions: DECIDER, accountId: ME });

    await screen.findByText("Aprobado, falta entregar", {}, TIMEOUT);
    expect(screen.getAllByRole("button", { name: cancelName })).toHaveLength(1);
    expect(screen.getAllByRole("button", { name: /Aprobar el reembolso/ })).toHaveLength(1);
  });

  it("offers no Cancel without payments:approve", async () => {
    serve({ refunds: creditRefundPage([APPROVED]) });
    renderCharges(at(), { permissions: REQUESTER, accountId: ME });

    await screen.findByText("Aprobado, falta entregar", {}, TIMEOUT);
    expect(screen.queryByRole("button", { name: cancelName })).not.toBeInTheDocument();
  });

  it("asks for the reason, cancels with the Idempotency-Key, and reads again the credit it frees and the refunds", async () => {
    const user = userEvent.setup();
    serve({ refunds: creditRefundPage([APPROVED]) });
    route("post", WRITE("cancel", APPROVED.id), creditRefundRecord(creditRefund({ id: APPROVED.id, status: "CANCELLED" }), 200));
    renderCharges(at(), { permissions: DECIDER, accountId: ME });
    await user.click(await screen.findByRole("button", { name: cancelName }, TIMEOUT));
    const dialog = within(await screen.findByRole("dialog", { name: "Cancelar el reembolso" }));

    await user.click(dialog.getByRole("button", { name: "Cancelar reembolso" }));
    expect((await dialog.findAllByText(/Este dato es obligatorio|entre 20 y 500/)).length).toBeGreaterThan(0);
    expect(sent("post", WRITE("cancel", APPROVED.id))).toHaveLength(0);
    await user.type(dialog.getByLabelText(/Motivo de la cancelación/), `  ${REASON}  `);
    await user.click(dialog.getByRole("button", { name: "Cancelar reembolso" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", WRITE("cancel", APPROVED.id));
    expect(post).toHaveLength(1);
    expect(JSON.parse(post[0]?.body ?? "{}")).toEqual({ reason: REASON });
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", CREDIT)).toHaveLength(2);
      expect(sent("get", REFUNDS)).toHaveLength(2);
    }, TIMEOUT);
    expect(await screen.findByText(/El reembolso quedó cancelado y el monto volvió al saldo a favor disponible/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it.each([
    ["credit-refund-already-decided", 409, /ya había sido decidida, cancelada o entregada/],
    ["credit-refund-not-approved", 409, /todavía no está aprobado/],
  ] as const)("tells the refusal %s of a cancellation in the dialog", async (code, status, text) => {
    const user = userEvent.setup();
    serve({ refunds: creditRefundPage([APPROVED]) });
    route("post", WRITE("cancel", APPROVED.id), problem(code, status));
    renderCharges(at(), { permissions: DECIDER, accountId: ME });
    await user.click(await screen.findByRole("button", { name: cancelName }, TIMEOUT));
    const dialog = within(await screen.findByRole("dialog", { name: "Cancelar el reembolso" }));
    await user.type(dialog.getByLabelText(/Motivo de la cancelación/), REASON);

    await user.click(dialog.getByRole("button", { name: "Cancelar reembolso" }));

    expect(await dialog.findByText(text, {}, TIMEOUT)).toBeInTheDocument();
  });
});

describe("the delivery of an approved refund", () => {
  const CASH = creditRefund({ id: "00000000-0000-4000-8000-000000b00002", status: "APPROVED", method: "CASH", requestedBy: OTHER });
  const TRANSFER = creditRefund({ id: "00000000-0000-4000-8000-000000b00003", status: "APPROVED", method: "BANK_TRANSFER", requestedBy: OTHER });
  const DELIVERY = { deliveredAt: "2026-11-02T13:00:00Z", deliveredBy: OTHER, ledgerTransactionId: "00000000-0000-4000-8000-000000c00001" };
  const deliverName = /Marcar entregado el reembolso de E-000001/;
  const CASHIER = [...READER, "cashbox:create"];
  const REGISTRAR = [...READER, "payments:create"];

  it("offers the delivery of cash to a cashier and the one of a transfer to who registers payments, and to nobody else", async () => {
    serve({ refunds: creditRefundPage([CASH, TRANSFER]) });
    const cashier = renderCharges(at(), { permissions: CASHIER, accountId: ME });
    await screen.findAllByText("Aprobado, falta entregar", {}, TIMEOUT);
    expect(screen.getAllByRole("button", { name: deliverName })).toHaveLength(1);
    cashier.unmount();

    serve({ refunds: creditRefundPage([CASH, TRANSFER]) });
    const registrar = renderCharges(at(), { permissions: REGISTRAR, accountId: ME });
    await screen.findAllByText("Aprobado, falta entregar", {}, TIMEOUT);
    expect(screen.getAllByRole("button", { name: deliverName })).toHaveLength(1);
    registrar.unmount();

    serve({ refunds: creditRefundPage([CASH, TRANSFER, PENDING]) });
    renderCharges(at(), { permissions: REQUESTER, accountId: ME });
    await screen.findAllByText("Aprobado, falta entregar", {}, TIMEOUT);
    expect(screen.queryByRole("button", { name: deliverName })).not.toBeInTheDocument();
  });

  it("delivers the cash with the Idempotency-Key and no body, then reads again the statement, the credit and the refunds, and announces the success", async () => {
    const user = userEvent.setup();
    serve({ refunds: creditRefundPage([CASH]) });
    route("post", WRITE("deliver-cash", CASH.id), creditRefundRecord(creditRefund({ ...CASH, status: "DELIVERED", delivery: DELIVERY }), 200));
    renderCharges(at(), { permissions: CASHIER, accountId: ME });
    await user.click(await screen.findByRole("button", { name: deliverName }, TIMEOUT));
    const dialog = within(await screen.findByRole("dialog", { name: "Marcar entregado el reembolso en efectivo" }));

    expect(dialog.getAllByText(/300\.00/).length).toBeGreaterThan(0);
    expect(dialog.getByText(/sale de su caja abierta/)).toBeInTheDocument();
    await user.click(dialog.getByRole("button", { name: "Marcar entregado" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", WRITE("deliver-cash", CASH.id));
    expect(post).toHaveLength(1);
    expect(post[0]?.body).toBe("");
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", STATEMENT)).toHaveLength(2);
      expect(sent("get", CREDIT)).toHaveLength(2);
      expect(sent("get", REFUNDS)).toHaveLength(2);
    }, TIMEOUT);
    expect(await screen.findByText(/El reembolso quedó entregado. El estado de cuenta, el saldo y la caja ya se actualizaron/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it.each([
    ["cash-session-not-open", 409, /necesita tener su propia caja abierta/],
    ["cash-expected-negative", 409, /por debajo de cero/],
    ["posting-accounts-incomplete", 409, /Faltan las cuentas de caja o de banco/],
    ["credit-refund-already-decided", 409, /ya había sido decidida, cancelada o entregada/],
    ["credit-refund-not-approved", 409, /todavía no está aprobado/],
  ] as const)("tells the refusal %s of a delivery of cash in the dialog, with the trace id", async (code, status, text) => {
    const user = userEvent.setup();
    serve({ refunds: creditRefundPage([CASH]) });
    route("post", WRITE("deliver-cash", CASH.id), problem(code, status, { traceId: "01J8Z4K2QF9P0X" }));
    renderCharges(at(), { permissions: CASHIER, accountId: ME });
    await user.click(await screen.findByRole("button", { name: deliverName }, TIMEOUT));
    const dialog = within(await screen.findByRole("dialog", { name: "Marcar entregado el reembolso en efectivo" }));

    await user.click(dialog.getByRole("button", { name: "Marcar entregado" }));

    expect(await dialog.findByText(text, {}, TIMEOUT)).toBeInTheDocument();
    expect(dialog.getByText(/01J8Z4K2QF9P0X/)).toBeInTheDocument();
  });

  it("repeats the same Idempotency-Key of a delivery after an unknown outcome and renews it after a definite refusal", async () => {
    const user = userEvent.setup();
    serve({ refunds: creditRefundPage([CASH]) });
    route(
      "post",
      WRITE("deliver-cash", CASH.id),
      "network-error",
      problem("cash-session-not-open", 409),
      creditRefundRecord(creditRefund({ ...CASH, status: "DELIVERED", delivery: DELIVERY }), 200),
    );
    renderCharges(at(), { permissions: CASHIER, accountId: ME });
    await user.click(await screen.findByRole("button", { name: deliverName }, TIMEOUT));
    const dialog = within(await screen.findByRole("dialog", { name: "Marcar entregado el reembolso en efectivo" }));
    const submit = () => user.click(dialog.getByRole("button", { name: "Marcar entregado" }));

    await submit();
    await waitFor(() => {
      expect(sent("post", WRITE("deliver-cash", CASH.id))).toHaveLength(1);
      expect(dialog.getByRole("button", { name: "Marcar entregado" })).toBeEnabled();
    }, TIMEOUT);
    await submit();
    expect(await dialog.findByText(/necesita tener su propia caja abierta/, {}, TIMEOUT)).toBeInTheDocument();
    await waitFor(() => {
      expect(dialog.getByRole("button", { name: "Marcar entregado" })).toBeEnabled();
    }, TIMEOUT);
    await submit();

    await waitFor(() => {
      expect(sent("post", WRITE("deliver-cash", CASH.id))).toHaveLength(3);
    }, TIMEOUT);
    const [first, second, third] = sent("post", WRITE("deliver-cash", CASH.id)).map((entry) => entry.headers.get("Idempotency-Key"));
    expect(second).toBe(first);
    expect(third).not.toBe(first);
  });

  it("asks the bank and the reference of a transfer, sends nothing until both hold, and delivers with the Idempotency-Key", async () => {
    const user = userEvent.setup();
    serve({ refunds: creditRefundPage([TRANSFER]) });
    route(
      "post",
      WRITE("deliver-transfer", TRANSFER.id),
      creditRefundRecord(creditRefund({ ...TRANSFER, status: "DELIVERED", delivery: { ...DELIVERY, bankName: "Atlántida", bankReference: "TRF-001234" } }), 200),
    );
    renderCharges(at(), { permissions: REGISTRAR, accountId: ME });
    await user.click(await screen.findByRole("button", { name: deliverName }, TIMEOUT));
    const dialog = within(await screen.findByRole("dialog", { name: "Marcar entregado el reembolso por transferencia" }));

    await user.click(dialog.getByRole("button", { name: "Marcar entregado" }));
    expect((await dialog.findAllByText("Este dato es obligatorio.")).length).toBeGreaterThan(0);
    await user.type(dialog.getByLabelText(/^Banco/), "Atlántida");
    await user.type(dialog.getByLabelText(/Referencia de la transferencia/), "abc");
    await user.click(dialog.getByRole("button", { name: "Marcar entregado" }));
    expect((await dialog.findAllByText("La referencia debe tener de 4 a 40 caracteres.")).length).toBeGreaterThan(0);
    expect(sent("post", WRITE("deliver-transfer", TRANSFER.id))).toHaveLength(0);
    await user.clear(dialog.getByLabelText(/Referencia de la transferencia/));
    await user.type(dialog.getByLabelText(/Referencia de la transferencia/), " TRF-001234 ");
    await user.click(dialog.getByRole("button", { name: "Marcar entregado" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);
    const post = sent("post", WRITE("deliver-transfer", TRANSFER.id));
    expect(post).toHaveLength(1);
    expect(JSON.parse(post[0]?.body ?? "{}")).toEqual({ bankName: "Atlántida", reference: "TRF-001234" });
    expect(post[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(sent("get", STATEMENT)).toHaveLength(2);
      expect(sent("get", CREDIT)).toHaveLength(2);
      expect(sent("get", REFUNDS)).toHaveLength(2);
    }, TIMEOUT);
    expect(await screen.findByText(/El reembolso quedó entregado. El estado de cuenta y el saldo ya se actualizaron/, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("puts the errors of a 400 of a delivery by transfer under their fields", async () => {
    const user = userEvent.setup();
    serve({ refunds: creditRefundPage([TRANSFER]) });
    route("post", WRITE("deliver-transfer", TRANSFER.id), problem("validation-failed", 400, { errors: [{ field: "reference", reason: "size" }] }));
    renderCharges(at(), { permissions: REGISTRAR, accountId: ME });
    await user.click(await screen.findByRole("button", { name: deliverName }, TIMEOUT));
    const dialog = within(await screen.findByRole("dialog", { name: "Marcar entregado el reembolso por transferencia" }));
    await user.type(dialog.getByLabelText(/^Banco/), "Atlántida");
    await user.type(dialog.getByLabelText(/Referencia de la transferencia/), "TRF-001234");

    await user.click(dialog.getByRole("button", { name: "Marcar entregado" }));

    expect(await dialog.findByRole("link", { name: "La referencia debe tener de 4 a 40 caracteres." }, TIMEOUT)).toHaveAttribute("href", "#credit-refund-reference");
  });
});
