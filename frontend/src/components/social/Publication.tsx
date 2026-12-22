import {useEffect,useState} from 'react';
import {createPortal} from 'react-dom';
import {useSWRConfig} from 'swr';
import {Button} from '@/components/ui/Button';
import {Modal} from '@/components/ui/Modal';
import {useAuth} from '@/state/AuthContext';
import {apiFetch} from '@/lib/api';
import {dateLabel,muted,usePrivacy,card,useList} from './common';
import {Audience,Toggle,audiences} from './Visibility';
import {Summary,SetList} from './Feed';
import type {WorkoutDetail,FeedItem} from './types';

const pathFor=(date:string)=>`/api/social/publications/${date}/`;
function Composer({day,close,saved}:{day:WorkoutDetail;close:()=>void;saved:(value:WorkoutDetail)=>void}){
 const {token}=useAuth();const privacy=usePrivacy();
 const [form,setForm]=useState({audience:day.published?day.audience:'friends',caption:day.caption??'',show_weights:!!day.show_weights,show_tonnage:!!day.show_tonnage,comments_enabled:day.comments_enabled!==false});
 const [busy,setBusy]=useState(false);const [failed,setFailed]=useState(false);
 const preview={...day,...form,tonnage:form.show_tonnage?day.tonnage:null,sets:day.sets.map(set=>({...set,actual_weight:form.show_weights?set.actual_weight:null}))};
 async function save(){setBusy(true);setFailed(false);try{
 const result=await apiFetch<WorkoutDetail>(pathFor(day.date),{token,method:'PUT',body:JSON.stringify(form)});
 if(result.id!==day.id||result.date!==day.date||result.owner?.id!==day.owner.id||result.audience!==form.audience)throw new Error();saved(result);
 }catch{setFailed(true);setBusy(false)}}
 return createPortal(<Modal open title={day.published?'Изменить публикацию':'Поделиться тренировкой'} onClose={()=>{if(!busy)close()}} className="max-w-lg" footer={<>{failed&&<p role="alert" className="w-full text-sm text-red-500">Не удалось сохранить. Проверьте соединение и повторите.</p>}<Button className="w-full" loading={busy} onClick={save}>{day.published?'Сохранить публикацию':'Опубликовать'}</Button></>}>
 <fieldset disabled={busy} className="space-y-3 min-w-0 [overflow-wrap:anywhere]">
 <p className={muted}>{dateLabel(day.date)} · {day.day_name||day.program_name||'Тренировка'}</p>
 <textarea maxLength={1000} aria-label="Подпись" placeholder="Подпись к тренировке" className="form-field w-full" value={form.caption} onChange={e=>setForm({...form,caption:e.target.value})}/>
 <Audience manual value={form.audience} change={audience=>setForm({...form,audience})} friends={privacy.data?.friends_count}/>
 <div><Toggle label="Вес в подходах" checked={form.show_weights} change={show_weights=>setForm({...form,show_weights})}/>
 <Toggle label="Тоннаж" checked={form.show_tonnage} change={show_tonnage=>setForm({...form,show_tonnage})}/>
 <Toggle label="Разрешить комментарии" checked={form.comments_enabled} change={comments_enabled=>setForm({...form,comments_enabled})}/></div>
 <h3 className="font-semibold">Что увидят другие</h3>
 <section aria-label="Предпросмотр публикации" className={card+' space-y-2'}><p className={muted}>{day.owner.display_name} · {dateLabel(day.date)}</p><Summary item={preview}/><SetList data={preview}/>{!form.comments_enabled&&<p className={muted}>Комментарии отключены</p>}</section>
 </fieldset></Modal>,document.body);
}
export function Publication({date,entry}:{date:string;entry?:FeedItem}){
 const {user,token}=useAuth();const {mutate}=useSWRConfig();
 const [hiding,setHiding]=useState(false);const [hideError,setHideError]=useState(false);const [loaded,setLoaded]=useState<WorkoutDetail>();const [open,setOpen]=useState(false);
 const [failed,setFailed]=useState(false);const [attempt,setAttempt]=useState(0);
 const valid=loaded&&loaded.date===date&&loaded.owner.id===user?.id&&Array.isArray(loaded.sets);
 useEffect(()=>{if((!open && (entry || valid)) || (open && valid))return;let active=true;setFailed(false);
 apiFetch<WorkoutDetail>(pathFor(date),{token}).then(result=>{if(!active)return;if(result.date===date&&result.owner?.id===user?.id&&Array.isArray(result.sets)&&(!entry||(entry.id===result.id&&result.published)))setLoaded(result);else setFailed(true)}).catch(()=>{if(active)setFailed(true)});
 return ()=>{active=false};},[date,token,user?.id,attempt,entry,open,valid]);
 if(failed)return <Button variant="ghost" onClick={()=>setAttempt(a=>a+1)}>Проверить публикацию ещё раз</Button>;
 const item=entry ?? (valid ? loaded : undefined);if(!item)return null;
 function saved(value:WorkoutDetail){setOpen(false);setLoaded(entry?undefined:value);void mutate('/api/social/publications/');void mutate('/api/social/feed/');void mutate(`/api/social/workouts/${value.id}/`)}
 async function hide(value:FeedItem){setHiding(true);setHideError(false);try{await apiFetch(pathFor(date),{token,method:'DELETE'});if(valid)saved({...loaded!,published:false});else{await mutate('/api/social/publications/');void mutate('/api/social/feed/');void mutate(`/api/social/workouts/${value.id}/`)}setOpen(false)}catch{setHideError(true)}finally{setHiding(false)}}
 return <div className="flex flex-wrap items-center gap-2 mt-2 text-sm">{item.published&&<span>Опубликовано · {audiences[item.audience]}</span>}<Button variant="secondary" disabled={hiding} loading={open&&!valid} onClick={()=>setOpen(true)}>{item.published?'Изменить':'Поделиться'}</Button>{item.published&&<Button variant="ghost" loading={hiding} onClick={()=>hide(item)}>Скрыть</Button>}{hideError&&<p role="alert">Не удалось скрыть публикацию.</p>}{open&&valid&&<Composer day={loaded!} saved={saved} close={()=>{setOpen(false);if(entry)setLoaded(undefined)}}/>}</div>
}
export function Publications(){const [expanded,setExpanded]=useState(false);const list=useList<FeedItem>(expanded?'/api/social/publications/':null);return <div className="space-y-3"><Button variant="secondary" aria-expanded={expanded} onClick={()=>setExpanded(!expanded)}>Мои публикации</Button>
 {expanded&&<>{list.items.map(item=><article key={item.id} className={card}><p className={muted}>{dateLabel(item.date)}</p><h3 className="font-semibold">{[item.program_name,item.day_name].filter(Boolean).join(' · ')||'Тренировка'}</h3><p className="line-clamp-3 text-sm">{item.caption}</p><Publication entry={item} date={item.date}/></article>)}{list.data&&!list.items.length&&<div><p>Публикаций пока нет.</p><p className={muted}>Откройте завершённую тренировку и нажмите «Поделиться».</p></div>}{list.controls}</>}</div>}