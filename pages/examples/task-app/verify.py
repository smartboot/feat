"""Compile against published artifacts, then exercise a fresh database twice."""
import http.cookiejar
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
import unittest
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parent


def client():
    return urllib.request.build_opener(
        urllib.request.ProxyHandler({}),
        urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))


class Tasks(unittest.TestCase):
    def start(self):
        self.process = subprocess.Popen(
            ['java', '-cp', self.classpath, 'com.example.tasks.Bootstrap'],
            env=self.env, cwd=self.db.name)
        self.addCleanup(self.stop)
        for _ in range(100):
            if self.process.poll() is not None:
                self.fail('Application exited before listening')
            try:
                with socket.create_connection(('127.0.0.1', 18089), timeout=0.3):
                    return
            except OSError:
                time.sleep(0.15)
        self.fail('Application startup timed out')

    def stop(self):
        if self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(10)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()

    def request(self, browser, method, path, payload=None, status=200, success=True):
        data = json.dumps(payload).encode() if payload is not None else None
        req = urllib.request.Request('http://127.0.0.1:18089' + path, data,
                                     {'Content-Type': 'application/json'} if data else {},
                                     method=method)
        try:
            response = browser.open(req, timeout=5)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            body = response.read().decode()
            self.assertEqual(response.status, status, (method, path, body[:250]))
            result = json.loads(body)
            self.assertIs(result['success'], success, (method, path, result))
            print(method, path, status, success, flush=True)
            return result.get('data')

    def test_two_users_and_restart(self):
        with socket.socket() as probe:
            probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            probe.bind(('127.0.0.1', 18089))
        subprocess.run(['mvn', '-B', '-ntp', 'clean', 'compile',
                        'dependency:build-classpath', '-DincludeScope=runtime',
                        '-Dmdep.outputFile=target/cp.txt'], check=True, cwd=ROOT)
        self.classpath = str(ROOT / 'target/classes') + os.pathsep + (ROOT / 'target/cp.txt').read_text().strip()
        self.db = tempfile.TemporaryDirectory()
        self.addCleanup(self.db.cleanup)
        alice = dict(username='alice', password=secrets.token_hex(24))
        bob = dict(username='bob', password=secrets.token_hex(24))
        self.env = dict(os.environ, TASK_ALICE_PASSWORD=alice['password'], TASK_BOB_PASSWORD=bob['password'])
        self.start()
        a, b = client(), client()
        call = self.request
        call(client(), 'GET', '/tasks', status=401, success=False)
        call(client(), 'POST', '/login', dict(username='alice', password='wrong'), 401, False)
        call(a, 'POST', '/login', alice)
        call(b, 'POST', '/login', bob)
        call(a, 'POST', '/tasks', dict(title='  '), success=False)
        task = call(a, 'POST', '/tasks', dict(title='first', owner='bob'))
        path = '/tasks/' + task['id']
        self.assertEqual(call(a, 'GET', '/tasks'), [task])
        self.assertEqual(call(b, 'GET', '/tasks'), [])
        call(b, 'GET', path, success=False)
        call(b, 'PUT', path, dict(title='other'), success=False)
        call(b, 'DELETE', path, success=False)
        self.assertEqual(call(a, 'GET', path), task)
        call(a, 'PUT', path, dict(title='done', completed=True))
        call(a, 'POST', '/logout')
        call(a, 'GET', '/tasks', status=401, success=False)
        self.stop()
        self.start()
        a = client()
        call(a, 'POST', '/login', alice)
        saved = call(a, 'GET', path)
        self.assertEqual(saved['title'], 'done')
        self.assertIs(saved['completed'], True)
        call(a, 'DELETE', path)
        call(a, 'GET', path, success=False)
        self.assertEqual(call(a, 'GET', '/tasks'), [])


if __name__ == '__main__':
    unittest.main(verbosity=2)
