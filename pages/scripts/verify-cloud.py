"""Build the Cloud tutorial from its published snippets in an empty project."""
import argparse
import json
import re
import subprocess
import tempfile
import time
import urllib.request
import zipfile
import xml.etree.ElementTree as ET
from contextlib import contextmanager
from pathlib import Path

DOCS = Path(__file__).resolve().parents[1] / 'src/content/docs'
MAIN = 'com.example.tasks.Bootstrap'
SERVICE = 'META-INF/services/tech.smartboot.feat.cloud.CloudService'


def block(page, header):
    source = (DOCS / (page + '.mdx')).read_text(encoding='utf-8')
    return source.split('```' + header + '\n', 1)[1].split('\n```', 1)[0]


def request(path, method='GET', data=None):
    body = json.dumps(data).encode() if data is not None else None
    req = urllib.request.Request('http://127.0.0.1:8080' + path, body,
                                 {'Content-Type': 'application/json'}, method=method)
    with urllib.request.urlopen(req, timeout=5) as response:
        assert response.status == 200
        return response.read().decode()


@contextmanager
def serving(work, *args):
    proc = subprocess.Popen(['java', *args], cwd=work)
    try:
        for _ in range(100):
            if proc.poll() is not None:
                raise RuntimeError('Server exited during startup')
            try:
                assert request('/hello') == 'hello Feat Cloud'
                break
            except urllib.error.URLError:
                time.sleep(.2)
        else:
            raise RuntimeError('Server did not start')
        yield
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()


def tasks(suffix='', method='GET', payload=None, success=True):
    result = json.loads(request('/tasks' + suffix, method, payload))
    assert result['success'] is success, result
    return result.get('data')


def create():
    tasks('', 'POST', {'title': '   '}, False)
    task = tasks('', 'POST', {'title': '学习 Feat'})
    assert task['completed'] is False and task in tasks(), task
    return '/' + task['id']


def finish(path):
    assert tasks(path)['title'] == '学习 Feat'
    tasks(path, 'PUT', {'title': '验收', 'completed': True})
    updated = tasks(path)
    assert updated['completed'] and updated['title'] == '验收'
    tasks(path, 'DELETE')
    tasks(path, success=False)


def verify(work):
    def put(name, text):
        file = work / name
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text + '\n', encoding='utf-8')

    def mvn(*goals):
        subprocess.run(['mvn', '-B', '-ntp', 'clean', *goals], cwd=work, check=True)

    def start():
        mvn('compile', 'dependency:build-classpath', '-DincludeScope=runtime',
            '-Dmdep.outputFile=target/cp.txt')
        return serving(work, '-cp', 'target/classes:' + (work / 'target/cp.txt').read_text().strip(), MAIN)

    src = 'src/main/java/com/example/tasks/'
    first = 'building/first-business-application'
    db = 'cloud/mybatis'
    test = 'practices/testing'
    pom = block('cloud/index', 'xml title="pom.xml"')
    put('pom.xml', pom)
    put(src + 'Bootstrap.java', block('cloud/index', 'java title="Bootstrap.java"'))
    with start():
        print('PASS /hello', flush=True)

    for name in ['model/Task.java', 'service/TaskService.java', 'controller/TaskController.java']:
        put(src + name, block(first, f'java title="{name}"'))
    with start():
        finish(create())
        missing = create()
    with serving(work, '-cp', 'target/classes:' + (work / 'target/cp.txt').read_text().strip(), MAIN):
        tasks(missing, success=False)
    print('PASS in-memory CRUD and restart', flush=True)

    pom = pom.replace('</dependencies>', block(db, 'xml title="pom.xml"') + '</dependencies>')
    put('pom.xml', pom)
    for name in ['mapper/TaskMapper.java', 'service/TaskService.java']:
        put(src + name, block(db, f'java title="{name}"'))
    for lang, name in [('yaml', 'feat.yml'), ('xml', 'mybatis/mybatis-config.xml'),
                       ('sql', 'mybatis/ddl/schema.sql')]:
        put('src/main/resources/' + name, block(db, f'{lang} title="{Path(name).name}"'))
    with start():
        path = create()
    with serving(work, '-cp', 'target/classes:' + (work / 'target/cp.txt').read_text().strip(), MAIN):
        finish(path)
    print('PASS MyBatis H2 restart and CRUD', flush=True)

    xml = re.findall(r'```xml\n(.*?)\n```', (DOCS / (test + '.mdx')).read_text(), re.S)
    dependency, plugin = xml[:2]
    pom = pom.replace('</dependencies>', dependency + '</dependencies>')
    for name in ['CloudApiTest', 'TaskApiTest']:
        put(f'src/test/java/{name}.java', block(test, f'java title="{name}.java"'))

    # Merge into the starter's build, preserving the existing exec plugin.
    ns = 'http://maven.apache.org/POM/4.0.0'
    ET.register_namespace('', ns)
    project = ET.fromstring(pom)
    build = project.find('{*}build')
    plugins = build.find('{*}plugins')
    plugins.append(ET.fromstring(plugin))
    put('pom.xml', ET.tostring(project, encoding='unicode'))
    mvn('test', '-DfailIfNoTests=true')
    check_tests(work)

    shade = ET.fromstring(block('cloud/deployment', 'xml title="pom.xml"'))
    build.append(shade.find('finalName'))
    plugins.extend(shade.find('plugins'))
    put('pom.xml', ET.tostring(project, encoding='unicode'))
    verify_package(work)


def check_tests(work):
    for name in ['CloudApiTest', 'TaskApiTest']:
        report = ET.parse(work / f'target/surefire-reports/TEST-{name}.xml').getroot()
        assert int(report.get('tests')) > int(report.get('skipped')), name
    print('PASS generated route and task lifecycle tests', flush=True)


def verify_package(work):
    subprocess.run(['mvn', '-B', '-ntp', 'clean', 'package', '-DfailIfNoTests=true'],
                   cwd=work, check=True)
    check_tests(work)
    with zipfile.ZipFile(work / 'target/app.jar') as jar:
        assert (work / 'target/classes' / SERVICE).read_text().strip() in jar.read(SERVICE).decode()
        assert 'Main-Class: ' + MAIN in jar.read('META-INF/MANIFEST.MF').decode()
    deploy = work / 'deploy'
    deploy.mkdir()
    (work / 'target/app.jar').rename(deploy / 'app.jar')
    with serving(deploy, '-jar', 'app.jar'):
        path = create()
    with serving(deploy, '-jar', 'app.jar'):
        finish(path)
    print('PASS standalone Fat Jar, restart and CRUD')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--download', type=Path, help='Unpacked task-app in a temporary directory')
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as directory:
        if args.download:
            import shutil
            project = Path(directory) / 'task-app'
            shutil.copytree(args.download, project)
            verify_package(project)
        else:
            verify(Path(directory))
