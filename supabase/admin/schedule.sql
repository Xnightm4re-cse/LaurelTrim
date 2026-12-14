-- Store salon_project_url and salon_dispatch_secret in Supabase Vault before running.
create extension if not exists pg_cron;
create extension if not exists pg_net with schema extensions;
select cron.schedule('laurel-trim-dispatch','*/5 * * * *',$job$
 select net.http_post(
  url:=rtrim((select decrypted_secret from vault.decrypted_secrets where name='salon_project_url'),'/')||'/functions/v1/dispatch',
  headers:=jsonb_build_object('Content-Type','application/json','x-dispatch-key',(select decrypted_secret from vault.decrypted_secrets where name='salon_dispatch_secret')),
  body:='{}'::jsonb,timeout_milliseconds:=55000
 );
$job$);
