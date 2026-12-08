DROP POLICY IF EXISTS "Users manage their own push tokens" ON public.device_push_tokens;
CREATE POLICY "Users manage their own push tokens"
ON public.device_push_tokens
FOR ALL TO authenticated
USING ((SELECT auth.uid()) = user_id)
WITH CHECK ((SELECT auth.uid()) = user_id);

DROP POLICY IF EXISTS "users update own post reactions" ON public.post_likes;
CREATE POLICY "users update own post reactions"
ON public.post_likes
FOR UPDATE TO authenticated
USING ((SELECT auth.uid()) = user_id)
WITH CHECK (
  (SELECT auth.uid()) = user_id
  AND EXISTS (SELECT 1 FROM public.posts p WHERE p.id = post_likes.post_id)
);
