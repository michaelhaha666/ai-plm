#!/usr/bin/env python3
"""End-to-end checks of the HTTP API against a running back end with a fresh database.

    PLM_BASE=http://127.0.0.1:8080 python tests/api_smoke.py [section ...]

Uses only the standard library. Creates its own data with a random suffix, so it can be run repeatedly, but
do not point it at a production system. The exit code is 1 when a check fails.
"""
import datetime
import io
import json
import os
import sys
import time
import traceback
import urllib.error
import urllib.request
import uuid
import zipfile

BASE = os.environ.get('PLM_BASE', 'http://127.0.0.1:8080')
PASSWORD = os.environ.get('PLM_PASSWORD', 'Abcd@1234')
TAG = uuid.uuid4().hex[:6].upper()
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
PART_TYPE, DOC_TYPE = 2011, 2021  # types that the migrations install
TODAY = datetime.date.today()
INVALID, NOT_FOUND, REJECTED, DENIED = 10001, 10002, 10005, (70012, 70002)
failures = []
passed = 0


def day(offset):
    return (TODAY + datetime.timedelta(days=offset)).isoformat()


def raw(method, path, body=None, token=None, content_type='application/json'):
    data = body if isinstance(body, bytes) else None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(BASE + path, data=data, method=method)
    request.add_header('Content-Type', content_type)
    if token:
        request.add_header('Authorization', 'Bearer ' + token)
    try:
        return OPENER.open(request, timeout=90).read()
    except urllib.error.HTTPError as e:
        return e.read()


def call(method, path, body=None, token=None):
    text = raw(method, path, body, token)
    try:
        return json.loads(text)
    except ValueError:
        return {'code': 'RAW', 'data': None, 'message': text[:200].decode('utf-8', 'replace')}


class User:
    def __init__(self, name, password=PASSWORD):
        r = call('POST', '/api/auth/login', {'username': name, 'password': password})
        if r['code'] != 0:
            raise SystemExit(f'cannot log in as {name}: {r}')
        self.name, self.token = name, r['data']['token']

    def ok(self, method, path, body=None):
        """The data of a call that has to succeed; anything else ends the section."""
        r = call(method, path, body, self.token)
        if r['code'] != 0:
            raise AssertionError(f"{self.name}: {method} {path} -> {r['code']} {r.get('message')}")
        return r.get('data')

    def code(self, method, path, body=None):
        r = call(method, path, body, self.token)
        self.message = r.get('message')
        return r['code']

    def upload(self, name, content):
        b = 'b' + uuid.uuid4().hex
        body = (f'--{b}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\n'
                f'Content-Type: application/octet-stream\r\n\r\n').encode() + content + f'\r\n--{b}--\r\n'.encode()
        r = json.loads(raw('POST', '/api/files/upload', body, self.token, 'multipart/form-data; boundary=' + b))
        if r['code'] != 0:
            raise AssertionError(f'upload: {r}')
        return r['data']['id']


def check(name, condition, detail=''):
    global passed
    if condition:
        passed += 1
        return True
    failures.append(name)
    print(f'  FAIL {name}: {str(detail)[:400]}', flush=True)
    return False


def eq(name, actual, expected):
    return check(name, actual == expected, f'expected {expected!r}, got {actual!r}')


def refused(name, user, expected, method, path, body=None):
    """The call must fail with this code (or one of these codes)."""
    code = user.code(method, path, body)
    wanted = expected if isinstance(expected, tuple) else (expected,)
    return check(name, code in wanted, f'expected {wanted}, got {code} {user.message}')


def docx(text):
    out = io.BytesIO()
    with zipfile.ZipFile(out, 'w') as z:
        z.writestr('word/document.xml', '<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/'
                   f'wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>{text}</w:t></w:r></w:p></w:body></w:document>')
    return out.getvalue()


# ---------------------------------------------------------------- shared data

admin = engineer = viewer = nobody = None


def new_part(name, release=False, **more):
    d = admin.ok('POST', '/api/parts', {'name': f'{name} {TAG}', 'typeId': PART_TYPE, 'unit': 'PCS', 'sourceType': 'MAKE', **more})
    part = {'id': d['header']['id'], 'number': d['header']['partNumber'], 'rev': d['currentRevision']['id']}
    if release:
        release_part(part)
    return part


def release_part(part):
    if part.get('released'):
        return
    part['released'] = True
    for state in ('UNDER_REVIEW', 'RELEASED'):
        admin.ok('POST', f"/api/parts/{part['id']}/state", {'toState': state})


def new_bom(parent, children):
    # A BOM belongs to a released revision and takes only released parts
    for part in [parent] + [child for _, child, _ in children]:
        release_part(part)
    s = admin.ok('POST', '/api/bom/structures', {'parentPartRevisionId': parent['rev'], 'viewCode': 'DESIGN'})
    for number, child, quantity in children:
        admin.ok('POST', f"/api/bom/structures/{s['id']}/lines",
                 {'structureId': s['id'], 'lineNumber': number, 'childPartId': child['id'], 'quantity': quantity, 'unit': 'PCS'})
    return s['id']


# ---------------------------------------------------------------- sections

def numbering():
    a, b = new_part('num'), new_part('num')
    check('part numbers differ', a['number'] != b['number'], a)


def part_applications():
    body = {'appType': 'BASIC', 'title': f'application {TAG}', 'reason': 'needed for the test',
            'items': [{'name': f'applied part {TAG}', 'typeId': PART_TYPE, 'unit': 'PCS', 'sourceType': 'BUY'}]}
    refused('needs to see parts to apply', nobody, DENIED, 'POST', '/api/part-applications', body)
    refused('no items', engineer, INVALID, 'POST', '/api/part-applications', {**body, 'items': []})
    refused('advance needs a date', engineer, INVALID, 'POST', '/api/part-applications', {**body, 'appType': 'ADVANCE'})
    a = engineer.ok('POST', '/api/part-applications', body)
    path = f"/api/part-applications/{a['header']['id']}"
    eq('draft', a['header']['stateCode'], 'DRAFT')
    refused('draft cannot be approved', admin, (REJECTED, 10003), 'POST', path + '/approve', {})
    engineer.ok('PUT', path, {**body, 'title': 'changed ' + TAG})
    eq('submitted', engineer.ok('POST', path + '/submit')['header']['stateCode'], 'SUBMITTED')
    refused('applicant cannot approve', engineer, DENIED + (REJECTED,), 'POST', path + '/approve', {})
    refused('viewer cannot approve', viewer, DENIED + (NOT_FOUND,), 'POST', path + '/approve', {})
    check('waits on the workbench of the approver',
          any(t['code'] == a['header']['appNo'] for t in admin.ok('GET', '/api/workbench')['todos']))
    refused('rejection needs a reason', admin, INVALID, 'POST', path + '/reject', {})
    d = admin.ok('POST', path + '/approve', {'comment': 'fine'})
    eq('approved', d['header']['stateCode'], 'APPROVED')
    part = d['items'][0]['partId']
    check('approval created the part', part and d['items'][0]['partNumber'], d['items'])
    eq('the part has the name', admin.ok('GET', f'/api/parts/{part}')['header']['name'], f'applied part {TAG}')
    refused('approved only once', admin, (REJECTED, 10003), 'POST', path + '/approve', {})
    r = engineer.ok('POST', '/api/part-applications', body)
    path = f"/api/part-applications/{r['header']['id']}"
    engineer.ok('POST', path + '/submit')
    eq('rejected', admin.ok('POST', path + '/reject', {'comment': 'exists already'})['header']['stateCode'], 'REJECTED')
    engineer.ok('GET', '/api/part-applications?scope=ALL&keyword=' + TAG)
    eq('others see only their own', nobody.ok('GET', '/api/part-applications?scope=ALL')['total'], 0)
    refused('nor the details', viewer, DENIED, 'GET', path)


def duplicate_rules():
    rule = {'name': 'same name ' + TAG, 'keyFields': ['NAME', 'UNIT'], 'action': 'BLOCK', 'enabled': True}
    refused('viewer cannot add rules', viewer, DENIED, 'POST', '/api/dup-rules', rule)
    refused('unknown field', admin, INVALID, 'POST', '/api/dup-rules', {**rule, 'keyFields': ['NOPE']})
    # There is one rule for each scope. The one for all classes is changed here and put back below.
    old = next((x for x in admin.ok('GET', '/api/dup-rules') if not x.get('classificationId')), None)
    if old:
        check('one rule for each scope', admin.code('POST', '/api/dup-rules', rule) != 0)
    r = admin.ok('PUT', f"/api/dup-rules/{old['id']}", rule) if old else admin.ok('POST', '/api/dup-rules', rule)
    try:
        p = new_part('duplicate')
        same = {'name': f'  DUPLICATE　{TAG} ', 'typeId': PART_TYPE, 'unit': 'PCS', 'sourceType': 'MAKE'}
        c = admin.ok('POST', '/api/dup-rules/check', same)
        eq('finds the same name in other letters and spaces', [m['partNumber'] for m in c['matches']], [p['number']])
        eq('blocks', c['action'], 'BLOCK')
        check('creating it is refused', admin.code('POST', '/api/parts', same) != 0, admin.message)
        eq('another unit is another part', admin.ok('POST', '/api/dup-rules/check', {**same, 'unit': 'KG'})['matches'], [])
        admin.ok('PUT', f"/api/dup-rules/{r['id']}", {**rule, 'action': 'WARN'})
        eq('a warning does not stop', admin.code('POST', '/api/parts', same), 0)
        scan = admin.ok('GET', '/api/dup-rules/scan')
        groups = scan['groups']
        # A database with many duplicates gets only the first groups
        check('scan finds the pair', scan['groupCount'] > len(groups) or any(p['number'] in [x['partNumber'] for x in g['parts']] for g in groups), groups)
        refused('scan needs read permission', nobody, DENIED, 'GET', '/api/dup-rules/scan')
    finally:
        if old:
            admin.ok('PUT', f"/api/dup-rules/{old['id']}", old)
        else:
            admin.ok('DELETE', f"/api/dup-rules/{r['id']}")


def documents():
    word = 'zebrafish' + TAG.lower()
    root = admin.ok('POST', '/api/docs/folders', {'name': 'root ' + TAG})
    child = admin.ok('POST', '/api/docs/folders', {'name': 'child ' + TAG, 'parentId': root['id']})
    f = admin.upload('manual.docx', docx(f'The {word} pump needs oil'))
    d = admin.ok('POST', '/api/docs', {'typeId': DOC_TYPE, 'name': 'manual ' + TAG, 'folderId': child['id'], 'fileId': f, 'securityLevelCode': 'PUBLIC'})
    doc = d['header']['id'] if 'header' in d else d['id']

    def search(user):
        return [str(h['id']) for h in user.ok('GET', '/api/doc-search?q=' + word)['hits']]
    for _ in range(130):  # a job reads the text every minute
        if search(admin):
            break
        time.sleep(1)
    eq('full text finds the content', search(admin), [str(doc)])
    eq('words with a and i, which are stopwords by default', [h['id'] for h in admin.ok('GET', f'/api/doc-search?q=oil+{word}')['hits']], [str(doc)])
    eq('viewer finds it as well', search(viewer), [str(doc)])
    eq('others find nothing', search(nobody), [])

    # Rights on a folder add to those of the role and reach everything below it
    grants = [{'granteeType': 'USER', 'granteeId': nobody.ok('GET', '/api/auth/me')['id'], 'permBits': 1}]
    acl = f"/api/docs/folders/{root['id']}/acl"
    refused('viewer cannot set permissions', viewer, DENIED, 'PUT', acl, {'grants': grants})
    refused('closed without a right', nobody, DENIED + (NOT_FOUND,), 'GET', f'/api/docs/{doc}')
    admin.ok('PUT', acl, {'grants': grants})
    nobody.ok('GET', f'/api/docs/{doc}')
    eq('also in the search', search(nobody), [str(doc)])
    refused('reading is not changing', nobody, DENIED, 'POST', f'/api/docs/{doc}/checkout', {})
    admin.ok('PUT', acl, {'grants': []})
    refused('closed again', nobody, DENIED + (NOT_FOUND,), 'GET', f'/api/docs/{doc}')

    admin.ok('DELETE', f'/api/docs/{doc}')
    eq('deleted documents are not found', search(admin), [])
    check('in the recycle bin', any(str(x['id']) == str(doc) for x in admin.ok('GET', '/api/docs/recycle')))
    refused('viewer cannot restore', viewer, DENIED + (NOT_FOUND,), 'POST', f'/api/docs/recycle/docs/{doc}/restore')
    admin.ok('POST', f'/api/docs/recycle/docs/{doc}/restore')
    admin.ok('GET', f'/api/docs/{doc}')
    admin.ok('PUT', f'/api/docs/{doc}/folder', {'folderId': root['id']})
    admin.ok('DELETE', f"/api/docs/folders/{child['id']}")
    check('folder in the recycle bin', any(str(x['id']) == str(child['id']) for x in admin.ok('GET', '/api/docs/recycle')))
    admin.ok('POST', f"/api/docs/recycle/folders/{child['id']}/restore")


def changes():
    a, b = new_part('change top'), new_part('change child')
    s = new_bom(a, [('10', b, 2)])
    admin.ok('POST', f'/api/bom/structures/{s}/publish')
    before = admin.ok('POST', '/api/bom/baselines', {'baselineCode': 'BL1' + TAG, 'name': 'before ' + TAG, 'structureId': s, 'partRevisionId': a['rev'], 'partId': a['id']})
    after = admin.ok('POST', '/api/bom/baselines', {'baselineCode': 'BL2' + TAG, 'name': 'after ' + TAG, 'structureId': s, 'partRevisionId': a['rev'], 'partId': a['id']})
    for x in (before, after):  # only frozen content can be compared
        admin.ok('POST', f"/api/bom/baselines/{x['id']}/freeze")
    x = raw('GET', f"/api/bom/baselines/compare/export?fromId={before['id']}&toId={after['id']}", token=admin.token)
    check('comparison as Excel', x[:2] == b'PK', x[:200])
    x = raw('GET', f"/api/bom/baselines/compare/export?fromId={before['id']}&toId={after['id']}", token=nobody.token)
    check('comparison needs read permission', x[:2] != b'PK')
    change = admin.ok('POST', '/api/changes/ecr', {'name': 'change ' + TAG, 'description': 'test', 'seedPartIds': [b['id']]})['id']
    path = f'/api/changes/{change}/baselines'
    refused('viewer cannot add baselines', viewer, DENIED, 'POST', path, {'baselineId': before['id'], 'refRole': 'BEFORE'})
    refs = admin.ok('POST', path, {'baselineId': before['id'], 'refRole': 'BEFORE'})
    eq('baseline of the change', [str(r['baselineId']) for r in refs], [str(before['id'])])
    eq('change of the baseline', len(admin.ok('GET', f"/api/bom/baselines/{before['id']}/changes")), 1)
    g = admin.ok('GET', f"/api/changes/{change}/impact/graph?seedPartIds={b['id']}")
    check('impact graph reaches the assembly', a['number'] in json.dumps(g), g)
    refused('graph needs read permission', nobody, DENIED, 'GET', f'/api/changes/{change}/impact/graph')
    admin.ok('DELETE', f"{path}/{refs[0]['id']}")
    t = admin.ok('GET', '/api/print-templates?bizType=CHANGE_NOTICE&all=true')
    check('a print template exists', len(t) > 0, t)
    refused('viewer cannot change templates', viewer, DENIED, 'PUT', f"/api/print-templates/{t[0]['id']}", t[0])
    admin.ok('PUT', f"/api/print-templates/{t[0]['id']}", t[0])


def process():
    part, material = new_part('machined part', release=True), new_part('bar', release=True)
    tool = {'resourceCode': 'CNC-' + TAG, 'name': 'lathe', 'resourceType': 'EQUIPMENT', 'quantity': 1, 'stateCode': 'AVAILABLE'}
    refused('viewer cannot add resources', viewer, DENIED, 'POST', '/api/process/resources', tool)
    r = admin.ok('POST', '/api/process/resources', tool)
    gauge = admin.ok('POST', '/api/process/resources', {**tool, 'resourceCode': 'GA-' + TAG, 'name': 'gauge', 'resourceType': 'GAUGE',
                                                        'calibrationDue': day(-1)})
    check('duplicate code', admin.code('POST', '/api/process/resources', tool) != 0, admin.message)
    check('expired calibration is a problem', bool(gauge['problem']), gauge)
    route = admin.ok('POST', '/api/process/routes', {'partRevisionId': part['rev'], 'routeCode': 'RT-' + TAG,
                                                     'routeName': 'turning <b>', 'routeType': 'MAIN'})
    code = route['routeCode']
    op = admin.ok('POST', f'/api/process/routes/{code}/operations', {'opNo': '10', 'opName': 'turn', 'opType': 'INHOUSE', 'runTimeMin': 5})
    admin.ok('POST', f"/api/process/routes/{code}/operations/{op['id']}/steps", {'stepNo': '1', 'stepText': 'clamp'})
    links = admin.ok('POST', f"/api/process/resources/of-operation/{op['id']}", {'resourceId': r['id'], 'quantity': 2})
    check('more needed than there are', bool(links[0]['problem']), links)
    refused('used resources stay', admin, (REJECTED, 10003), 'DELETE', f"/api/process/resources/{r['id']}")
    refused('viewer cannot bind', viewer, DENIED, 'POST', f"/api/process/resources/of-operation/{op['id']}", {'resourceId': gauge['id']})
    eq('usage', admin.ok('GET', f"/api/process/resources/{r['id']}/usage")[0]['routeCode'], code)

    f = admin.ok('GET', '/api/process/resources/formulas')
    check('formulas are delivered', len(f) > 0, f)
    q = admin.ok('POST', '/api/process/resources/formulas', {'formulaCode': 'F' + TAG, 'name': 'plate', 'enabled': True,
                 'grossExpr': 'L*W*T*7.85/1000000', 'params': [{'code': c, 'label': c, 'unit': 'mm'} for c in 'LWT']})
    eq('quota', float(admin.ok('POST', f"/api/process/resources/formulas/{q['id']}/calculate", {'L': 1000, 'W': 100, 'T': 10})['gross']), 7.85)
    refused('missing value', admin, INVALID, 'POST', f"/api/process/resources/formulas/{q['id']}/calculate", {'L': 1})
    refused('broken formula', admin, INVALID, 'POST', '/api/process/resources/formulas',
            {'formulaCode': 'G' + TAG, 'name': 'x', 'grossExpr': 'L*(', 'params': [{'code': 'L', 'label': 'L'}]})

    templates = admin.ok('GET', '/api/process/cards/templates')
    template = next(t for t in templates if t['cardType'] == 'ROUTE')
    refused('viewer cannot make cards', viewer, DENIED, 'POST', '/api/process/cards', {'routeCode': code, 'templateId': template['id']})
    card = admin.ok('POST', '/api/process/cards', {'routeCode': code, 'templateId': template['id']})[0]
    path = f"/api/process/cards/{card['id']}"
    d = admin.ok('GET', path)
    eq('card has the operations', [o['opName'] for o in d['content']['operations']], ['turn'])
    eq('and the resources', d['content']['operations'][0]['resources'][0]['name'], 'lathe')
    eq('up to date', d['outdated'], False)
    refused('drafts are not handed out', admin, (REJECTED, 10003), 'POST', path + '/issues', {'station': 'line 1'})
    admin.ok('POST', f'/api/process/routes/{code}/operations', {'opNo': '20', 'opName': 'mill', 'opType': 'INHOUSE'})
    eq('outdated after a change', admin.ok('GET', path)['outdated'], True)
    admin.ok('DELETE', path)
    per_op = engineer.ok('POST', '/api/process/cards', {'routeCode': code, 'templateId': next(t for t in templates if t['cardType'] == 'OPERATION')['id']})
    eq('one card for each operation', len(per_op), 2)
    path = f"/api/process/cards/{per_op[0]['id']}"
    engineer.ok('POST', path + '/submit')
    refused('viewer cannot approve', viewer, DENIED, 'POST', path + '/approve', {})
    refused('return needs a reason', admin, INVALID, 'POST', path + '/reject', {})
    d = admin.ok('POST', path + '/approve', {})
    eq('released', d['header']['stateCode'], 'RELEASED')
    d = admin.ok('POST', path + '/issues', {'station': 'line 1', 'receiverId': admin.ok('GET', '/api/auth/me')['id']})
    issue = d['issues'][0]
    eq('handed out', issue['stateCode'], 'ISSUED')
    eq('received', admin.ok('POST', f"/api/process/cards/issues/{issue['id']}/ack")['issues'][0]['stateCode'], 'ACKED')
    eq('recalled', admin.ok('POST', f"/api/process/cards/issues/{issue['id']}/recall")['issues'][0]['stateCode'], 'RECALLED')
    refused('needs read permission', nobody, DENIED, 'GET', path)


def quality():
    a, b = new_part('assembly'), new_part('bad screw')
    s = new_bom(a, [('10', b, 4)])
    admin.ok('POST', f'/api/bom/structures/{s}/publish')
    body = {'title': 'thread broken ' + TAG, 'description': 'd', 'sourceType': 'INCOMING', 'severity': 'HIGH', 'partId': b['id'],
            'batchNo': 'B1', 'defectQty': 3, 'dueDate': day(-1)}
    refused('viewer cannot report', viewer, DENIED, 'POST', '/api/quality/issues', body)
    refused('only web links', admin, INVALID, 'POST', '/api/quality/issues', {**body, 'externalUrl': 'javascript:alert(1)'})
    q = admin.ok('POST', '/api/quality/issues', body)
    path = f"/api/quality/issues/{q['issue']['id']}"
    eq('overdue', q['issue']['overdue'], True)
    eq('revision is recorded', bool(q['issue']['partRevision']), True)
    refused('cannot skip steps', admin, (REJECTED, 10003), 'POST', path + '/transition', {'action': 'PASS', 'text': 'x'})
    refused('viewer cannot move it', viewer, DENIED + (REJECTED,), 'POST', path + '/transition', {'action': 'START'})
    engineer.ok('POST', path + '/transition', {'action': 'START'})  # and becomes responsible
    refused('cause needs text', engineer, INVALID, 'POST', path + '/transition', {'action': 'CAUSE'})
    eq('cause', engineer.ok('POST', path + '/transition', {'action': 'CAUSE', 'text': 'worn tool'})['issue']['stateCode'], 'ACTION')
    change = engineer.ok('POST', path + '/change')
    check('became a change request', bool(change['issue']['changeIssueNo']), change['issue'])
    check('only once', engineer.code('POST', path + '/change') != 0)
    engineer.ok('POST', path + '/transition', {'action': 'ACTION', 'text': 'replaced'})
    refused('no check of own work', engineer, REJECTED, 'POST', path + '/transition', {'action': 'PASS', 'text': 'x'})
    eq('failed check goes back', admin.ok('POST', path + '/transition', {'action': 'FAIL', 'text': 'again'})['issue']['stateCode'], 'ACTION')
    engineer.ok('POST', path + '/transition', {'action': 'ACTION', 'text': 'replaced again'})
    eq('closed', admin.ok('POST', path + '/transition', {'action': 'PASS', 'text': 'ok'})['issue']['stateCode'], 'CLOSED')
    i = {'inspectionNo': 'QC' + TAG, 'inspectionType': 'INCOMING', 'partId': b['id'], 'issueId': q['issue']['id'], 'batchNo': 'B1',
         'result': 'FAIL', 'inspectedQty': 10, 'defectQty': 3}
    refused('more defects than pieces', admin, INVALID, 'POST', '/api/quality/inspections', {**i, 'defectQty': 11})
    refused('viewer cannot add inspections', viewer, DENIED, 'POST', '/api/quality/inspections', i)
    admin.ok('POST', '/api/quality/inspections', i)
    t = admin.ok('GET', f"/api/quality/trace/{b['id']}")
    eq('trace finds the assembly', [u['ancestorPartNumber'] for u in t['usedBy']], [a['number']])
    eq('and the inspection', len(t['inspections']), 1)
    admin.ok('GET', '/api/quality/summary')
    refused('needs read permission', nobody, DENIED, 'GET', path)


def projects():
    body = {'name': 'project ' + TAG, 'category': 'NEW_PRODUCT', 'planStart': day(-10), 'planEnd': day(20)}
    refused('viewer cannot create', viewer, DENIED, 'POST', '/api/projects', body)
    refused('end before start', admin, INVALID, 'POST', '/api/projects', {**body, 'planEnd': day(-20)})
    p = admin.ok('POST', '/api/projects', body)
    pid = p['project']['id']
    path = f'/api/projects/{pid}'
    me = engineer.ok('GET', '/api/auth/me')
    engineer_id = me['id']

    def task(name, **more):
        rows = admin.ok('POST', path + '/tasks', {'name': name, 'taskType': 'TASK', **more})
        return next(t['id'] for t in rows if t['name'] == name)
    phase = task('design', taskType='PHASE')
    a = task('a', parentId=phase, planStart=day(0), planEnd=day(4), assigneeId=engineer_id, planHours=10)
    b = task('b', parentId=phase, planStart=day(2), planEnd=day(6), planHours=30)
    m = task('done', taskType='MILESTONE', planEnd=day(6))
    admin.ok('PUT', f'{path}/tasks/{b}/predecessors', {'predecessors': [{'predecessorId': a, 'lagDays': 0}]})
    admin.ok('PUT', f'{path}/tasks/{m}/predecessors', {'predecessors': [{'predecessorId': b, 'lagDays': 0}]})
    refused('no circles', admin, 10003, 'PUT', f'{path}/tasks/{a}/predecessors', {'predecessors': [{'predecessorId': m}]})
    rows = {t['name']: t for t in admin.ok('GET', path + '/tasks')}
    eq('overlap is a conflict', rows['b']['conflict'], True)
    rows = {t['name']: t for t in admin.ok('POST', path + '/reschedule')}
    eq('moved behind its predecessor', (rows['b']['planStart'], rows['b']['planEnd']), (day(5), day(9)))
    eq('nothing overlaps any more', any(t['conflict'] for t in rows.values()), False)
    eq('chain is critical', (rows['a']['critical'], rows['b']['critical']), (True, True))
    eq('phase spans its tasks', (rows['design']['planStart'], rows['design']['planEnd']), (day(0), day(9)))
    engineer.ok('GET', path)
    admin.ok('POST', path + '/transition', {'action': 'START'})
    refused('others cannot report', viewer, DENIED, 'POST', f'/api/projects/tasks/{a}/report', {'progress': 50})
    engineer.ok('POST', f'/api/projects/tasks/{a}/report', {'progress': 40})
    eq('progress weighted by hours, a milestone counts as one', admin.ok('GET', path)['project']['progress'], 9)

    f = admin.upload('p.docx', docx('x'))
    doc = admin.ok('POST', '/api/docs', {'typeId': DOC_TYPE, 'name': 'spec ' + TAG, 'fileId': f})
    doc = doc['header']['id'] if 'header' in doc else doc['id']
    d = admin.ok('POST', path + '/deliverables', {'name': 'spec', 'taskId': a, 'required': True})[0]
    refused('task waits for its deliverable', engineer, (REJECTED, 10003), 'POST', f'/api/projects/tasks/{a}/report', {'progress': 100})
    engineer.ok('POST', f"/api/projects/deliverables/{d['id']}/submit", {'targetType': 'DOC', 'targetId': doc})
    refused('no review by the submitter', engineer, DENIED + (REJECTED,), 'POST', f"/api/projects/deliverables/{d['id']}/review", {'approve': True})
    d = admin.ok('POST', f"/api/projects/deliverables/{d['id']}/review", {'approve': True})[0]
    eq('accepted', d['stateCode'], 'APPROVED')
    engineer.ok('POST', f'/api/projects/tasks/{a}/report', {'progress': 100})

    refused('not into the future', engineer, INVALID, 'POST', '/api/projects/timesheets', {'taskId': a, 'workDate': day(1), 'hours': 1})
    refused('a day has 24 hours', engineer, INVALID, 'POST', '/api/projects/timesheets', {'taskId': a, 'workDate': day(0), 'hours': 25})
    engineer.ok('POST', '/api/projects/timesheets', {'taskId': a, 'workDate': day(0), 'hours': 6})
    check('hours submitted', engineer.ok('POST', '/api/projects/timesheets/submit', {'from': day(-6), 'to': day(0)}) >= 1)
    waiting = [t for t in admin.ok('GET', f'/api/projects/timesheets?scope=TODO&projectId={pid}')]
    eq('manager sees them', len(waiting), 1)
    refused('no approval by others', engineer, DENIED + (REJECTED,), 'POST', '/api/projects/timesheets/review', {'ids': [waiting[0]['id']], 'approve': True})
    admin.ok('POST', '/api/projects/timesheets/review', {'ids': [waiting[0]['id']], 'approve': True})
    eq('hours count', float(admin.ok('GET', path)['project']['approvedHours']), 6.0)
    refused('open tasks keep it open', admin, (REJECTED, 10003), 'POST', path + '/transition', {'action': 'CLOSE'})
    for t in (b, m):
        admin.ok('POST', f'/api/projects/tasks/{t}/report', {'progress': 100})
    eq('closed', admin.ok('POST', path + '/transition', {'action': 'CLOSE'})['project']['stateCode'], 'CLOSED')
    refused('needs read permission', nobody, DENIED, 'GET', path)
    admin.ok('GET', '/api/reports/PROJECT')


def configurator():
    top, motor220, motor380, box, screw = (new_part(n) for n in ('machine', 'motor 220', 'motor 380', 'box', 'screw'))
    new_bom(box, [('10', screw, 2)])
    new_bom(top, [('10', motor220, 1), ('20', motor380, 1), ('30', box, 1)])
    item = {'itemCode': 'CFG' + TAG, 'name': 'machine', 'rootPartId': top['id']}
    refused('viewer cannot create', viewer, DENIED, 'POST', '/api/configurator/items', item)
    d = admin.ok('POST', '/api/configurator/items', item)
    path = f"/api/configurator/items/{d['item']['id']}"
    admin.ok('POST', path + '/variables', {'varCode': 'VOLT', 'name': 'voltage', 'valueType': 'ENUM', 'options': [{'value': '220'}, {'value': '380'}]})
    admin.ok('POST', path + '/variables', {'varCode': 'LEN', 'name': 'length', 'valueType': 'NUMBER', 'min': 100, 'max': 3000})

    def rule(kind, expression, parent=top, child=None, line=None, message=None):
        return {'ruleType': kind, 'expression': expression, 'message': message, 'lineNumber': line,
                'parentPartId': parent['id'] if child else None, 'childPartId': child['id'] if child else None}
    refused('unknown variable', admin, INVALID, 'POST', path + '/rules', rule('LINE', 'NOPE == 1', child=motor220, line='10'))
    refused('broken expression', admin, INVALID, 'POST', path + '/rules', rule('LINE', 'VOLT ==', child=motor220, line='10'))
    refused('no such line', admin, (INVALID, NOT_FOUND, REJECTED), 'POST', path + '/rules', rule('LINE', 'VOLT == "220"', child=screw, line='10'))
    admin.ok('POST', path + '/rules', rule('LINE', 'VOLT == "220"', child=motor220, line='10'))
    admin.ok('POST', path + '/rules', rule('LINE', 'VOLT == "380"', child=motor380, line='20'))
    admin.ok('POST', path + '/rules', rule('QUANTITY', 'ceil(LEN / 500) * 2', parent=box, child=screw, line='10'))
    admin.ok('POST', path + '/rules', rule('CONSTRAINT', 'LEN <= 2000 || VOLT == "380"', message='long machines need 380 V'))

    def evaluate(**values):
        return admin.ok('POST', path + '/evaluate', {'values': values})
    r = evaluate(VOLT='380', LEN='1200')
    needs = {n['partNumber']: float(n['quantity']) for n in r['parts']}
    eq('lines and quantities', needs, {motor380['number']: 1.0, screw['number']: 6.0})
    eq('one line removed', r['removed'], 1)
    eq('constraint', evaluate(VOLT='220', LEN='2500')['problems'], ['long machines need 380 V'])
    check('missing value', evaluate(VOLT='220')['problems'])
    check('value out of range', evaluate(VOLT='220', LEN='5')['problems'])
    check('unknown option', evaluate(VOLT='110', LEN='200')['problems'])
    eq('check finds no errors', admin.ok('GET', path + '/check')['errors'], [])
    refused('invalid selections are not saved', admin, INVALID, 'POST', path + '/instances', {'name': 'x', 'values': {'VOLT': '220', 'LEN': '2500'}})
    i = admin.ok('POST', path + '/instances', {'name': 'order 1', 'values': {'VOLT': '380', 'LEN': '1200'}})
    x = raw('GET', f"/api/configurator/instances/{i['header']['id']}/export", token=admin.token)
    check('Excel', x[:2] == b'PK', x[:200])
    refused('used in saved instances', admin, (REJECTED, 10003), 'DELETE', path)
    viewer.ok('GET', path)
    viewer.ok('POST', path + '/evaluate', {'values': {'VOLT': '380', 'LEN': '1200'}})
    refused('needs read permission', nobody, DENIED, 'GET', path)


def api_keys():
    k = admin.ok('POST', '/api/ai/keys', {'keyName': 'key ' + TAG, 'userId': admin.ok('GET', '/api/auth/me')['id']})
    key_id, secret = k['id'], k['token']
    admin.ok('PUT', f'/api/ai/keys/{key_id}/limits', {'ratePerMinute': 2, 'dailyQuota': 100})
    codes = []
    for _ in range(4):
        q = urllib.request.Request(BASE + '/mcp', data=json.dumps({'jsonrpc': '2.0', 'id': 1, 'method': 'tools/list'}).encode(), method='POST')
        q.add_header('Content-Type', 'application/json')
        q.add_header('Authorization', f'Bearer {secret}')
        try:
            codes.append(OPENER.open(q, timeout=30).status)
        except urllib.error.HTTPError as e:
            codes.append(e.code)
    eq('third call in a minute is refused', codes, [200, 200, 429, 429])


SECTIONS = [numbering, part_applications, duplicate_rules, documents, changes, process, quality, projects, configurator, api_keys]


def main():
    global admin, engineer, viewer, nobody
    admin, engineer, viewer = User('admin'), User('engineer'), User('viewer')
    name = 'nobody' + TAG.lower()
    admin.ok('POST', '/api/admin/users', {'username': name, 'password': PASSWORD, 'displayName': name, 'roleIds': []})
    nobody = User(name)
    wanted = sys.argv[1:]
    for section in SECTIONS:
        if wanted and section.__name__ not in wanted:
            continue
        print(section.__name__, flush=True)
        try:
            section()
        except Exception as e:  # the other sections still say something useful
            failures.append(section.__name__)
            print(f'  STOPPED {type(e).__name__}: {e}')
            if not isinstance(e, AssertionError):
                traceback.print_exc()
    print(f'\n{passed} checks passed, {len(failures)} failed')
    return 1 if failures else 0


if __name__ == '__main__':
    sys.exit(main())
