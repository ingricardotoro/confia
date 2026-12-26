import { describe, expect, it } from "vitest";
import { rangeContinuity } from "../../shared/test-support/continuity-responses.ts";
import { leftoverOf } from "./continuity-model.ts";
import { continuityRangeSearch, continuitySearch } from "./reporting-search.ts";

// What the report says of the numbers a range has not consumed, and the search of its two views. The counts are the server's: nothing here computes one.
describe("the numbers a range has not consumed", () => {
  it.each(["pending", "active"] as const)("are «disponibles» in a %s range, which can still issue them", (status) => {
    expect(leftoverOf(rangeContinuity({ status, availableNumbers: 993, unusedNumbers: 0 }))).toEqual({ kind: "available", count: 993 });
  });

  it.each(["suspended", "expired", "exhausted"] as const)("are «no utilizados» in a %s range, apart from the gaps", (status) => {
    expect(leftoverOf(rangeContinuity({ status, availableNumbers: 0, unusedNumbers: 40 }))).toEqual({ kind: "unused", count: 40 });
  });

  it("an exhausted range of the exact size has none unused, and says zero", () => {
    expect(leftoverOf(rangeContinuity({ status: "exhausted", availableNumbers: 0, unusedNumbers: 0 }))).toEqual({ kind: "unused", count: 0 });
  });
});

describe("the search of the continuity views", () => {
  it("keeps what holds and drops what does not, so a bad address never breaks the screen", () => {
    expect(continuitySearch.parse({ page: 3, pageSize: 50, sort: "rangeFrom:desc", documentType: "credit_note", status: "expired" })).toEqual({
      page: 3,
      pageSize: 50,
      sort: "rangeFrom:desc",
      documentType: "credit_note",
      status: "expired",
    });
    expect(continuitySearch.parse({ page: 0, pageSize: 7, sort: "name:asc", documentType: "x", status: "y" })).toEqual({ page: 1, pageSize: 25 });
  });

  it("orders the list only by the fields the API accepts", () => {
    for (const field of ["establishmentCode", "rangeFrom", "authorizedOn", "issuanceDeadline"]) {
      expect(continuitySearch.parse({ sort: `${field}:asc` }).sort).toBe(`${field}:asc`);
    }
    expect(continuitySearch.parse({ sort: "cai:asc" }).sort).toBeUndefined();
  });

  it("pages the voided numbers of a range and orders them only by the number", () => {
    expect(continuityRangeSearch.parse({ page: 2, sort: "sequenceNumber:desc" })).toEqual({ page: 2, pageSize: 25, sort: "sequenceNumber:desc" });
    expect(continuityRangeSearch.parse({ sort: "issuedAt:asc" }).sort).toBeUndefined();
  });
});
