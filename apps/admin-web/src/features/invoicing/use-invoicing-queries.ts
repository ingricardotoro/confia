import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { RegisterCaiRangeRequest, SuspendCaiRangeRequest } from "@confia/contracts/admin";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { useAuthorizedSend } from "../../shared/api/authorized-send.tsx";
import type { ApiResult } from "../../shared/api/http.ts";
import {
  activateCaiRange,
  getCaiRange,
  listCaiRanges,
  registerCaiRange,
  suspendCaiRange,
  type CaiRange,
  type CaiRangeListParams,
} from "../../shared/api/invoicing-operations.ts";
import { caiRangeKeys } from "./invoicing-keys.ts";

/** One page of CAI ranges, as the server pages, filters and orders it. The page on screen stays until the next arrives. */
export function useCaiRangeList(params: CaiRangeListParams) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: caiRangeKeys.list(params),
    queryFn: () => send((token) => listCaiRanges(token, params)),
    placeholderData: keepPreviousData,
  });
}

/** One CAI range with its consumption as of today in Honduras. */
export function useCaiRangeDetail(id: string) {
  const send = useAuthorizedSend();
  return useQuery({
    queryKey: caiRangeKeys.detail(id),
    queryFn: () => send((token) => getCaiRange(token, id)),
  });
}

/** The answers after which what is on screen is out of date: the range is not in the state it was shown in, another one took its place, it expired, or it does not exist. */
const STALE_CODES: ReadonlySet<string> = new Set(["invalid-cai-range-state", "cai-range-expired", "cai-range-active-exists", "resource-not-found"]);

/**
 * What every write of the CAI ranges has in common. A range is fiscal configuration and moves no money, so nothing is optimistic and no
 * `Idempotency-Key` is sent; the mutation never repeats by itself, and the dialog that sends it is busy until the answer arrives. When
 * the server confirms, every list and every detail of the ranges is read again before the mutation resolves, so the screen shows what
 * the server holds (the status, the activator, the consumption). When the server says the range is no longer what the screen assumed,
 * the same read happens.
 */
function useCaiRangeWrite<Variables>(operation: (token: string, variables: Variables) => Promise<ApiResult<CaiRange>>) {
  const send = useAuthorizedSend();
  const queryClient = useQueryClient();
  return useMutation<CaiRange, Error, Variables>({
    mutationFn: (variables) => send((token) => operation(token, variables)),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: caiRangeKeys.all }),
    onError: async (error) => {
      if (error instanceof ApiFailure && error.result.kind === "problem" && STALE_CODES.has(error.result.problem.code)) {
        await queryClient.invalidateQueries({ queryKey: caiRangeKeys.all });
      }
    },
  });
}

export const useCaiRangeRegister = () => useCaiRangeWrite<RegisterCaiRangeRequest>((token, body) => registerCaiRange(token, body));

export const useCaiRangeActivate = () => useCaiRangeWrite<{ readonly id: string }>((token, { id }) => activateCaiRange(token, id));

export const useCaiRangeSuspend = () =>
  useCaiRangeWrite<{ readonly id: string; readonly body: SuspendCaiRangeRequest }>((token, { id, body }) => suspendCaiRange(token, id, body));
