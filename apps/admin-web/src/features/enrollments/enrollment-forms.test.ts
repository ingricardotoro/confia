import { describe, expect, it } from "vitest";
import {
  bookletBodyOf,
  enrollBodyOf,
  initialBookletValues,
  initialEnrollValues,
  validateBooklet,
  validateEnroll,
} from "./enrollment-forms.ts";

const STUDENT = "11111111-1111-4111-8111-111111111111";
const SECTION = "22222222-2222-4222-8222-222222222222";
const enroll = (bookletNumber: string) => ({ ...initialEnrollValues(), studentId: STUDENT, sectionId: SECTION, enrolledOn: "2026-03-02", bookletNumber });

describe("the booklet number of an enrollment", () => {
  it("is left out of the enroll body when it is empty, and sent as typed otherwise", () => {
    expect(enrollBodyOf(enroll(""))).toEqual({ studentId: STUDENT, sectionId: SECTION, enrolledOn: "2026-03-02" });
    expect(enrollBodyOf(enroll("T-2026/0457"))).toEqual({ studentId: STUDENT, sectionId: SECTION, enrolledOn: "2026-03-02", bookletNumber: "T-2026/0457" });
  });

  it("is optional when enrolling and starts empty", () => {
    expect(initialEnrollValues().bookletNumber).toBe("");
    expect(validateEnroll(enroll(""))).toEqual({});
  });

  it("accepts the shapes the server accepts, up to 30 characters", () => {
    for (const value of ["0457", "T-2026/0457", "A b", "x".repeat(30)]) {
      expect(validateEnroll(enroll(value))).toEqual({});
      expect(validateBooklet({ bookletNumber: value })).toEqual({});
    }
  });

  it("refuses 31 characters as too long", () => {
    expect(validateEnroll(enroll("x".repeat(31)))).toEqual({ bookletNumber: "too-long" });
    expect(validateBooklet({ bookletNumber: "x".repeat(31) })).toEqual({ bookletNumber: "too-long" });
  });

  it("refuses characters outside the format: a tilde, a hash, a leading separator or a line break", () => {
    for (const value of ["Ñandú", "T#1", "-123", "/1", " a", "a\nb", "a_b"]) {
      expect(validateEnroll(enroll(value))).toEqual({ bookletNumber: "format" });
      expect(validateBooklet({ bookletNumber: value })).toEqual({ bookletNumber: "format" });
    }
  });

  it("starts the change form on the current number, or empty when there is none", () => {
    expect(initialBookletValues("T-2026/0457")).toEqual({ bookletNumber: "T-2026/0457" });
    expect(initialBookletValues(null)).toEqual({ bookletNumber: "" });
    expect(initialBookletValues(undefined)).toEqual({ bookletNumber: "" });
  });

  it("sends the change as the number, or as null to remove it", () => {
    expect(bookletBodyOf({ bookletNumber: "T-2026/0458" })).toEqual({ bookletNumber: "T-2026/0458" });
    expect(bookletBodyOf({ bookletNumber: "" })).toEqual({ bookletNumber: null });
  });
});
