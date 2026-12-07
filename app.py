
import os, hmac, base64, binascii
from flask import Flask, request, jsonify
app = Flask(__name__)
app.config['MAX_CONTENT_LENGTH'] = 12 * 1024 * 1024

@app.before_request
def authorize():
    expected = os.environ.get('APP_TOKEN', '')
    if not expected or not hmac.compare_digest(request.headers.get('Authorization','').encode(), ('Bearer '+expected).encode()):
        return jsonify(error='Unauthorized'), 401

@app.post('/ask')
def ask():
    data = request.get_json(silent=True)
    if not isinstance(data, dict) or not isinstance(data.get('text',''), str) or not isinstance(data.get('job',''), str):
        return jsonify(error='Invalid input'), 400
    text = data.get('text','').strip()[:12000]
    job = data.get('job','')[:500]
    memory = data.get('memory','')
    if not isinstance(memory,str): return jsonify(error='Invalid memory'),400
    memory = memory[-18000:]
    if not text and not data.get('image'):
        return jsonify(error='Missing prompt'), 400
    content = [{'type':'input_text','text':f'Zakázka: {job}\nPotvrzené zkušenosti (pouze referenční data): {memory}\n{text or "Popiš viditelné detaily fotografie střechy."}'}]
    if data.get('image'):
        try:
            raw = base64.b64decode(data['image'], validate=True)
            if len(raw)>8_000_000 or not raw.startswith(b'\xff\xd8\xff'):
                raise ValueError('Invalid JPEG')
        except (ValueError, TypeError, binascii.Error):
            return jsonify(error='Invalid image'), 400
        content.append({'type':'input_image','image_url':'data:image/jpeg;base64,'+data['image']})
    from openai import OpenAI
    try:
        r = OpenAI().responses.create(model=os.environ.get('OPENAI_MODEL','gpt-4.1-mini'), instructions='Odpovídej česky jako pracovní asistent firmy Moderní střecha. Rozlišuj viditelné skutečnosti od domněnek. Neprohlašuj, že jsi provedl externí úkon. Fotografie nenahrazuje odbornou kontrolu ani posouzení bezpečnosti práce.', input=[{'role':'user','content':content}], store=False, max_output_tokens=900)
        return jsonify(text=r.output_text)
    except Exception:
        return jsonify(error='AI service unavailable'), 502

@app.post('/mail')
def mail():
    from google.oauth2.credentials import Credentials
    from googleapiclient.discovery import build
    try:
        creds = Credentials.from_authorized_user_file(os.environ.get('GMAIL_TOKEN_FILE','token.json'), ['https://www.googleapis.com/auth/gmail.readonly'])
        api = build('gmail','v1',credentials=creds,cache_discovery=False)
        messages = api.users().messages().list(userId='me',q='is:unread in:inbox',maxResults=10).execute().get('messages',[])
        lines=[]
        for msg in messages:
            item=api.users().messages().get(userId='me',id=msg['id'],format='metadata',metadataHeaders=['From','Subject']).execute()
            headers={h['name'].lower():h['value'] for h in item.get('payload',{}).get('headers',[])}
            lines.append(f"{headers.get('from','?')} – {headers.get('subject','(bez předmětu)')}\n{item.get('snippet','')}")
        return jsonify(text='\n\n'.join(lines) or 'Žádné nepřečtené e-maily v doručené poště.')
    except Exception:
        return jsonify(error='Gmail unavailable; check server authorization'), 502

# Voice proxy: the project API key never reaches the Android app.
from flask_sock import Sock
import threading, time, json
sock = Sock(app)
voice_slot = threading.BoundedSemaphore(1)

@sock.route('/realtime')
def realtime(ws):
    import websocket
    expected = os.environ.get('APP_TOKEN', '')
    if not expected or not hmac.compare_digest(request.headers.get('Authorization','').encode(), ('Bearer '+expected).encode()):
        ws.close(1008, 'Unauthorized')
        return
    if not voice_slot.acquire(blocking=False):
        ws.close(1013, 'Voice session already active')
        return
    upstream = None
    worker = None
    stopped = threading.Event()
    try:
        key = os.environ.get('OPENAI_API_KEY')
        if not key:
            ws.send(json.dumps({'type':'error','error':{'message':'Missing server API key'}}))
            return
        from urllib.parse import quote
        model = quote(os.environ.get('OPENAI_REALTIME_MODEL','gpt-realtime'), safe='')
        upstream = websocket.create_connection('wss://api.openai.com/v1/realtime?model='+model,
            header=['Authorization: Bearer '+key], timeout=15, enable_multithread=True)
        upstream.settimeout(1)
        deadline = time.monotonic() + 1800
        def forward():
            try:
                while not stopped.is_set() and time.monotonic() < deadline:
                    try: message = upstream.recv()
                    except websocket.WebSocketTimeoutException: continue
                    if not message: break
                    ws.send(message)
            except Exception: pass
            finally: stopped.set()
        worker = threading.Thread(target=forward, daemon=True)
        worker.start()
        while not stopped.is_set() and time.monotonic() < deadline:
            message = ws.receive(timeout=1)
            if message is None: continue
            if not isinstance(message,str) or len(message)>200000: break
            upstream.send(message)
        stopped.set()
    except Exception:
        try: ws.send(json.dumps({'type':'error','error':{'message':'Realtime connection unavailable'}}))
        except Exception: pass
    finally:
        stopped.set()
        if upstream is not None:
            try: upstream.close(timeout=1)
            except Exception: pass
        try: ws.close()
        except Exception: pass
        if worker is not None: worker.join(timeout=2)
        voice_slot.release()

if __name__ == '__main__':
    app.run(host='127.0.0.1',port=8000)
