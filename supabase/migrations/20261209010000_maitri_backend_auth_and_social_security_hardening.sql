-- Maitri backend hardening: Google-only client auth and social RPC access control.
-- The mobile client must authenticate before these privileged workflows are callable.
REVOKE ALL ON FUNCTION public.get_or_create_direct_conversation(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_or_create_direct_conversation(uuid) TO authenticated;

REVOKE ALL ON FUNCTION public.send_friend_request(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.send_friend_request(uuid) TO authenticated;

-- Do not let arbitrary signed-in users join any conversation by inserting their own
-- membership row. The direct-chat RPC validates accepted friendship and block status.
DROP POLICY IF EXISTS "creator adds members or user joins self" ON public.conversation_members;
CREATE POLICY "conversation creator adds members"
ON public.conversation_members
FOR INSERT
TO authenticated
WITH CHECK (
  EXISTS (
    SELECT 1
    FROM public.conversations c
    WHERE c.id = conversation_members.conversation_id
      AND c.created_by = (SELECT auth.uid())
  )
);
