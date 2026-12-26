import { describe, expect, it } from "vitest";
import { problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { rangeContinuity, rangeContinuityPage, sequenceContinuityDetail } from "../test-support/continuity-responses.ts";
import { getSequenceContinuity, listSequenceContinuity } from "./sequence-continuity-operations.ts";

// The two reads of the fiscal sequence continuity over the real transport and the test server: the path, the query (paging, order and the two filters travel to the server),
// the bearer token, the schema each answer must meet, and that nothing is ever written (no body, no Idempotency-Key).
installMswServer();

const BASE = "/api/v1/invoicing/sequence-continuity";
const ID = "7f9c24e8-3b1a-4d6e-9f2a-1c5b8a7d3e40";
const query = () => Object.fromEntries(new URLSearchParams(requests()[0]?.search));

describe("the sequence continuity operations", () => {
  it("lists with page, size, sort and both filters as query parameters, and the bearer token, and nothing else", async () => {
    route("get", BASE, rangeContinuityPage([rangeContinuity()]));

    const result = await listSequenceContinuity("tok-1", { page: 1, size: 25, sort: "rangeFrom,desc", documentType: "credit_note", status: "suspended" });

    expect(result.kind).toBe("ok");
    expect(query()).toEqual({ page: "1", size: "25", sort: "rangeFrom,desc", documentType: "credit_note", status: "suspended" });
    expect(requests()[0]?.method).toBe("GET");
    expect(requests()[0]?.headers.get("Authorization")).toBe("Bearer tok-1");
    expect(requests()[0]?.headers.get("Idempotency-Key")).toBeNull();
  });

  it("does not send a filter that is absent", async () => {
    route("get", BASE, rangeContinuityPage([]));

    await listSequenceContinuity("tok", { page: 0, size: 25 });

    expect(query()).toEqual({ page: "0", size: "25" });
  });

  it("reads one range by its encoded id, paging its voided numbers", async () => {
    route("get", `${BASE}/${ID}`, sequenceContinuityDetail());

    const result = await getSequenceContinuity("tok", ID, { page: 2, size: 50, sort: "sequenceNumber,desc" });

    expect(result.kind === "ok" && result.data.range.id).toBe(rangeContinuity().id);
    expect(requests()[0]?.path).toBe(`${BASE}/${ID}`);
    expect(query()).toEqual({ page: "2", size: "50", sort: "sequenceNumber,desc" });
    expect(requests()[0]?.headers.get("Authorization")).toBe("Bearer tok");
  });

  it("answers a refusal as the problem the server sent", async () => {
    route("get", `${BASE}/${ID}`, problem("resource-not-found", 404));

    const result = await getSequenceContinuity("tok", ID, { page: 0, size: 25 });

    expect(result.kind).toBe("problem");
  });

  it("refuses an answer that breaks the contract", async () => {
    route("get", BASE, { status: 200, body: { items: [{ id: "x" }], page: 0, size: 25, total: 1 }, contentType: "application/json" });

    const result = await listSequenceContinuity("tok", { page: 0, size: 25 });

    expect(result.kind).not.toBe("ok");
  });
});
