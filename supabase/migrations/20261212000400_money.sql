create table private.gateway_attempts(id text primary key default substr(replace(gen_random_uuid()::text,'-',''),1,28),
 payment_id uuid not null unique references payments, method text not null, checkout_url text, created_at timestamptz not null default now());
create table private.redemptions(payment_id uuid primary key references payments, card_id uuid not null references gift_cards);
create function private.points(c uuid,n int,why text,k text) returns void language plpgsql set search_path=public,pg_temp as $$
begin
 if n=0 or c is null then return; end if;
 insert into loyalty_transactions(customer_id,points,reason,event_key) values(c,n,why,k) on conflict(event_key) do nothing;
 if found then
  update loyalty_accounts set points=points+n where customer_id=c;
  perform private.notify((select profile_id from customers where id=c),'rewards','Loyalty balance updated',n||' points · '||why,k);
 end if;
end $$;
create function private.settle(pid uuid,channel text,ref text,bank text) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare p payments; a appointments; sub subscriptions; start_time timestamptz; finish_time timestamptz; commission numeric; referee uuid;
begin
 select * into strict p from payments where id=pid for update;
 if p.paid_at is not null then
  perform private.must(p.method=channel and p.provider_ref is not distinct from ref,'This invoice was collected by a different tender');
  return jsonb_build_object('id',p.id,'status',p.status);
 end if;
 perform 1 from customers where id=p.customer_id for update;
 if channel in ('cash','complimentary','gift_card') then perform private.must(not exists(select from private.gateway_attempts where payment_id=pid),'Online checkout is already open'); end if;
 update payments set method=channel,provider_ref=ref,bank_ref=bank,paid_at=now(),status='successful' where id=pid;
 if p.appointment_id is not null then
  select * into strict a from appointments where id=p.appointment_id and status='completed';
  commission:=round(p.amount*(a.snapshot->>'commission_pct')::numeric/100,2);
  insert into employee_commissions(employee_id,payment_id,amount,event_key) values(a.employee_id,p.id,commission,'sale-'||p.id);
  perform private.points(p.customer_id,floor(p.amount*(a.snapshot->>'points_per_unit')::numeric)::int,'Completed visit','sale-'||p.id);
  if p.amount>0 then
   select referred_by into referee from customers where id=p.customer_id;
   if not exists(select from loyalty_transactions where customer_id=referee and event_key like 'referral-'||p.customer_id||'/%' group by customer_id having sum(points)>0) then
    perform private.points(referee,(select referral_points from branches where id=p.branch_id),'Customer referral','referral-'||p.customer_id||'/'||p.id);
   end if;
  end if;
 elsif p.subscription_id is not null then
  select * into strict sub from subscriptions where id=p.subscription_id and status='pending' for update;
  start_time:=now();
  if sub.parent_id is not null then select greatest(now(),expires_at) into start_time from subscriptions where id=sub.parent_id; end if;
  finish_time:=start_time+make_interval(months=>(sub.terms->>'months')::int);
  -- Prepaid renewal extends the existing term and preserves the current member's access.
  if start_time>now() then
   update subscriptions set expires_at=finish_time,auto_renew=sub.auto_renew where id=sub.parent_id and status='active';
   if found then update subscriptions set status='expired',starts_at=start_time,expires_at=finish_time where id=sub.id;
   else start_time:=now(); end if;
  end if;
  if start_time<=now() then
   update subscriptions set status=case when expires_at<=now() then 'expired' else 'cancelled' end, auto_renew=false
    where customer_id=p.customer_id and status='active';
   update subscriptions set status='active',starts_at=start_time,expires_at=start_time+make_interval(months=>(sub.terms->>'months')::int) where id=sub.id;
  end if;
  insert into subscription_transactions values(pid,sub.id,now());
  perform private.notify((select profile_id from customers where id=p.customer_id),'membership','Membership payment received',sub.terms->>'tier','plan-'||p.id);
 else update gift_cards set active=true,balance=face_value where id=p.gift_card_id;
 end if;
 perform private.notify((select profile_id from customers where id=p.customer_id),'operations','Receipt available',p.currency||' '||p.amount,'paid-'||p.id);
 perform private.notify_staff(p.branch_id,'cash.collect','Payment received',p.currency||' '||p.amount,'paid-'||p.id);
 return jsonb_build_object('id',p.id,'status','successful');
end $$;
create function private.purchase_plan(c uuid,plan uuid,renew boolean,parent uuid default null) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare pl membership_plans; terms jsonb; sub uuid; pid uuid; pending subscriptions; b uuid;
begin
 select branch_id into strict b from customers where id=c for update;
 select * into strict pl from membership_plans where id=plan and active and branch_id=b for share;
 select * into pending from subscriptions where customer_id=c and status='pending';
 if pending.id is not null then
  perform private.must(pending.plan_id=plan,'Settle or cancel the pending membership first');
  return jsonb_build_object('id',(select id from payments where subscription_id=pending.id));
 end if;
 select to_jsonb(m)||jsonb_build_object('months',pl.months,'price',pl.price) into strict terms from membership_benefits m where branch_id=b and tier=pl.tier;
 insert into subscriptions(customer_id,plan_id,auto_renew,terms,parent_id) values(c,pl.id,renew,terms,parent) returning id into sub;
 insert into payments(branch_id,customer_id,subscription_id,amount,currency) values(b,c,sub,pl.price,(select currency from branches where id=b)) returning id into pid;
 if pl.price=0 then perform private.settle(pid,'complimentary',null,null); end if;
 return jsonb_build_object('id',pid);
end $$;
create function private.renew_expired(s subscriptions) returns void language plpgsql set search_path=public,pg_temp as $$
declare invoice jsonb; p payments; g gift_cards;
begin
 invoice:=private.purchase_plan(s.customer_id,s.plan_id,true,s.id);
 select * into strict p from payments where id=(invoice->>'id')::uuid for update;
 if p.paid_at is not null then return; end if;
 select * into g from gift_cards where customer_id=s.customer_id and branch_id=p.branch_id and active and private.spendable(id)>=p.amount order by balance,id limit 1 for update;
 if g.id is not null and private.spendable(g.id)>=p.amount then
  update gift_cards set balance=balance-p.amount where id=g.id;
  insert into private.redemptions values(p.id,g.id);
  perform private.settle(p.id,'gift_card',null,null);
 else perform private.notify((select profile_id from customers where id=s.customer_id),'membership','Renewal invoice available','Open your wallet to continue your membership.','renew-'||p.id);
 end if;
end $$;
create function private.refund(pid uuid,v numeric,why text,ref text) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare p payments; a appointments; returned numeric; original numeric; posted numeric; original_points int; posted_points int; r uuid; card gift_cards;
begin
 select * into strict p from payments where id=pid for update;
 if ref is not null then select id into r from refunds where payment_id=pid and provider_ref=ref; if found then return jsonb_build_object('id',r); end if; end if;
 perform private.must(p.paid_at is not null and v>0 and round(v,2)=v and length(trim(why))>0,'Invalid refund');
 select coalesce(sum(amount),0)+v into returned from refunds where payment_id=pid;
 perform private.must(returned<=p.amount,'Refund exceeds the collected amount');
 if p.gift_card_id is not null then
  select * into strict card from gift_cards where id=p.gift_card_id for update;
  perform private.must(card.balance>=v,'Refund exceeds the unspent gift balance');
  update gift_cards set active=balance>v,balance=balance-v where id=card.id;
 end if;
 if p.subscription_id is not null then
  if returned=p.amount then update subscriptions set status='cancelled',auto_renew=false where id=p.subscription_id; end if;
 end if;
 insert into refunds(payment_id,amount,reason,provider_ref) values(pid,v,why,ref) returning id into r;
 update payments set status=case when returned=amount then 'refunded' else 'partially_refunded' end where id=pid;
 if p.method='gift_card' then update gift_cards set balance=balance+v,active=true where id=(select card_id from private.redemptions where payment_id=pid); end if;
 if p.appointment_id is not null then
  select * into strict a from appointments where id=p.appointment_id;
  select amount into strict original from employee_commissions where event_key='sale-'||pid;
  select sum(amount) into posted from employee_commissions where payment_id=pid;
  insert into employee_commissions(employee_id,payment_id,amount,event_key) values(a.employee_id,pid,round(original*(p.amount-returned)/p.amount,2)-posted,'refund-'||r);
  original_points:=floor(p.amount*(a.snapshot->>'points_per_unit')::numeric)::int;
  select coalesce(sum(points),0) into posted_points from loyalty_transactions where customer_id=p.customer_id and
   (event_key='sale-'||pid or event_key in (select 'refund-'||id from refunds where payment_id=pid));
  perform private.points(p.customer_id,floor(original_points*(p.amount-returned)/p.amount)::int-posted_points,'Visit refund','refund-'||r);
 end if;
 if p.appointment_id is not null and returned=p.amount and not exists(select from payments where customer_id=p.customer_id and appointment_id is not null and amount>0 and status in ('successful','partially_refunded')) then
  perform private.points(l.customer_id,-sum(l.points)::int,'Referral refund','referral-'||p.customer_id||'/refund-'||r) from loyalty_transactions l
  where l.event_key like 'referral-'||p.customer_id||'/%' group by l.customer_id having sum(l.points)>0;
 end if;
 return jsonb_build_object('id',r);
end $$;
create function private.money(action text,i jsonb) returns jsonb language plpgsql set search_path=public,pg_temp as $$
declare c uuid:=private.customer(); b uuid:=private.branch(); p payments; sub subscriptions; g gift_cards; pid uuid;
begin
 if action='plan_buy' then return private.purchase_plan(c,(i->>'plan_id')::uuid,coalesce((i->>'auto_renew')::boolean,false)); end if;
 if action in ('plan_renewal','plan_cancel') then
  perform 1 from payments where subscription_id=(i->>'id')::uuid and customer_id=c for update;
  select * into strict sub from subscriptions where id=(i->>'id')::uuid and customer_id=c for update;
  if action='plan_renewal' then update subscriptions set auto_renew=(i->>'enabled')::boolean where id=sub.id and status='active';
  else
   perform private.must(not exists(select from payments pt join private.gateway_attempts gw on gw.payment_id=pt.id where pt.subscription_id=sub.id and pt.paid_at is null),'Checkout is open for this membership');
   update subscriptions set status='cancelled',auto_renew=false where id=sub.id;
   update payments set status='failed' where subscription_id=sub.id and paid_at is null;
  end if;
  return jsonb_build_object('id',sub.id);
 elsif action='gift_buy' then
  insert into gift_cards(customer_id,branch_id,face_value) values(c,b,(i->>'amount')::numeric) returning * into g;
  insert into payments(branch_id,customer_id,gift_card_id,amount,currency) values(b,c,g.id,g.face_value,(select currency from branches where id=b)) returning id into pid;
  return jsonb_build_object('id',pid);
 end if;
 select * into strict p from payments where id=(i->>'id')::uuid and branch_id=b for update;
 perform private.must(p.status not in ('failed') or p.subscription_id is null or exists(select from subscriptions where id=p.subscription_id and status='pending'),'Invoice is closed');
 if action='cash' then perform private.require('cash.collect',b); return private.settle(p.id,'cash',null,null);
 elsif action='gift_redeem' then
  perform private.must(c=p.customer_id and p.gift_card_id is null and p.paid_at is null,'This invoice cannot be paid with a gift card');
  select * into strict g from gift_cards where code=(i->>'code')::uuid and active and branch_id=b for update;
  perform private.must(private.spendable(g.id)>=p.amount,'Insufficient gift balance');
  update gift_cards set balance=balance-p.amount where id=g.id;
  insert into private.redemptions values(p.id,g.id);
  return private.settle(p.id,'gift_card',null,null);
 elsif action='refund' then perform private.require('refund.manage',b);
  perform private.must(p.method in ('cash','gift_card'),'Verify the refund with the payment provider');
  return private.refund(p.id,(i->>'amount')::numeric,i->>'reason',null);
 end if;
 raise exception 'Unknown payment action';
end $$;

create function public.gateway_begin(pid uuid,channel text) returns jsonb language plpgsql security definer set search_path=public,pg_temp as $$
declare p payments; g private.gateway_attempts; u profiles; c customers;
begin
 select * into strict p from payments where id=pid and customer_id=private.customer() and paid_at is null and status in ('pending','failed')
  and (subscription_id is null or exists(select from subscriptions where id=payments.subscription_id and status='pending')) for update;
 update payments set status='pending' where id=pid;
 perform private.must(channel in ('online','card','bkash','nagad') and p.amount>0 and p.currency='BDT','Unsupported payment option');
 select * into strict u from profiles where id=auth.uid();
 select * into strict c from customers where id=p.customer_id;
 perform private.must(nullif(trim(u.email),'') is not null and nullif(trim(u.phone),'') is not null and nullif(trim(c.billing_address),'') is not null and
 nullif(trim(c.billing_city),'') is not null and nullif(trim(c.billing_country),'') is not null,'Add your email, contact phone and billing address in Account before online checkout');
 insert into private.gateway_attempts(payment_id,method) values(pid,channel) on conflict(payment_id) do nothing;
 select * into strict g from private.gateway_attempts where payment_id=pid;
 return jsonb_build_object('transaction',g.id,'url',g.checkout_url,'amount',p.amount,'currency',p.currency,'method',g.method,'name',u.full_name,'email',u.email,'phone',u.phone,'address',c.billing_address,'city',c.billing_city,'country',c.billing_country);
end $$;
create function public.gateway_saved(tx text,url text) returns void language sql security definer set search_path=public,pg_temp as $$
 update private.gateway_attempts set checkout_url=url where id=tx and checkout_url is null
$$;
create function public.gateway_verified(tx text,total numeric,ccy text,validation text,bank text) returns jsonb language plpgsql security definer set search_path=public,pg_temp as $$
declare p payments; g private.gateway_attempts;
begin
 select * into strict g from private.gateway_attempts where id=tx;
 select * into strict p from payments where id=g.payment_id for update;
 perform private.must(total=p.amount and ccy=p.currency and length(validation)>0,'Gateway verification mismatch');
 return private.settle(p.id,g.method,validation,bank);
end $$;

revoke execute on function
 private.points(uuid,int,text,text),
 private.settle(uuid,text,text,text),
 private.purchase_plan(uuid,uuid,boolean,uuid),
 private.renew_expired(subscriptions),
 private.refund(uuid,numeric,text,text),
 private.money(text,jsonb),
 public.gateway_begin(uuid,text),
 public.gateway_saved(text,text),
 public.gateway_verified(text,numeric,text,text,text)
 from public,anon,authenticated;
