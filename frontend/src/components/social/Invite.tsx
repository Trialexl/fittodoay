import {useState} from 'react';
import {createPortal} from 'react-dom';
import {QRCodeSVG} from 'qrcode.react';
import {useAuth} from '@/state/AuthContext';
import {Button} from '@/components/ui/Button';
import {Modal} from '@/components/ui/Modal';
import {muted} from './common';
export function Invite(){
 const {user}=useAuth();const [url,setUrl]=useState('');const [message,setMessage]=useState('');
 if(!user)return null;
 async function send(share:boolean){try{if(share){await navigator.share({title:'FitTODOay',url});}else{await navigator.clipboard.writeText(url);setMessage('Ссылка скопирована');}}catch(e){if((e as Error).name!=='AbortError')setMessage('Выделите ссылку и скопируйте вручную.')}}
 return <><Button onClick={()=>{setMessage('');setUrl(`https://${location.host}/social?invite=${user.id}`)}}><svg width="18" height="18" viewBox="0 0 18 18" aria-hidden="true"><path stroke="currentColor" strokeWidth="2" d="M9 2v14M2 9h14"/></svg>Пригласить</Button>
 {url && createPortal(<Modal open title="Пригласить друга" onClose={()=>setUrl('')} className="max-w-md"><div className="grid justify-items-center gap-3 text-center"><QRCodeSVG aria-label="QR-код приглашения" value={url} size={208} marginSize={4}/><p className={muted}>После входа откроется ваш профиль. Ссылка не даёт доступа к тренировкам.</p><p className="select-all text-sm [overflow-wrap:anywhere]">{url}</p>{typeof navigator.share==='function'&&<Button onClick={()=>send(true)}>Поделиться</Button>}<Button variant="secondary" onClick={()=>send(false)}>Скопировать ссылку</Button><p role="status">{message}</p></div></Modal>,document.body)}</>
}
