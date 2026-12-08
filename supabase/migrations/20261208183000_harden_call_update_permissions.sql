-- Prevent call participants from changing the caller/callee identity or call type.
revoke update on table public.calls from authenticated;
grant update (status, answer_sdp, ended_at, updated_at) on table public.calls to authenticated;
