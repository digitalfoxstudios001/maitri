REVOKE ALL ON FUNCTION public.get_or_create_direct_conversation(uuid) FROM anon;
GRANT EXECUTE ON FUNCTION public.get_or_create_direct_conversation(uuid) TO authenticated;
REVOKE ALL ON FUNCTION public.send_friend_request(uuid) FROM anon;
GRANT EXECUTE ON FUNCTION public.send_friend_request(uuid) TO authenticated;
