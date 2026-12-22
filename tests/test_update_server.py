import os
import pathlib
import shutil
import subprocess
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / 'update-server.sh'


class Deployment(unittest.TestCase):
    def run_script(self, *args, fail='', same='', partial=''):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            shutil.copy(SCRIPT, root)
            for name in ['docker-compose.yml','docker-compose.prod.yml','.env','calls']:
                (root / name).touch()
            for command in ['git','docker','curl','sleep','sudo']:
                tool = root / command
                tool.write_text('''#!/bin/bash
name=${0##*/}
if [[ $name == sudo ]]; then exec "$@"; fi
if [[ $1 == compose ]]; then shift 5; fi
echo "$name $*" >> calls
if [[ $FAIL && "$*" == *"$FAIL"* ]]; then exit 1; fi
case "$name $*" in
 'git branch '*) echo main;;
 'git rev-parse '*) echo 1234567;;
 'docker config --images'*) echo redis:7; echo docker.io/trialexl/fittodoay-backend:latest; echo docker.io/trialexl/fittodoay-frontend:latest;;
 'docker ps -q '*) echo "$3";;
 'docker inspect '*'.Image'*) if [[ $* == *backend* || $* == *technique-worker* ]]; then if [[ -f switched || $SAME || ( $PARTIAL && $* != *technique-worker* ) ]]; then echo sha256:bbbbbbbbbbbb; else echo sha256:aaaaaaaaaaaa; fi; else if [[ -f switched || $SAME ]]; then echo sha256:dddddddddddd; else echo sha256:cccccccccccc; fi; fi;;
 'docker inspect '*) echo running:0;;
 'docker image inspect '*) if [[ $* == *frontend* ]]; then echo sha256:dddddddddddd; else echo sha256:bbbbbbbbbbbb; fi;;
 'docker image ls '*) echo trialexl/fittodoay-backend:rollback-8680715; echo trialexl/fittodoay-backend:rollback-aaaaaaaaaaaa-cccccccccccc; echo unrelated:rollback-test;;
 'docker up '*backend) touch switched;;
 'docker exec '*printenv*) echo https://example.invalid;;
 'docker top '*) echo 'python manage.py process_technique_reviews';;
 'curl '*api/social/feed/*) echo 401;;
 'curl '*) echo 200;;
esac
exit 0
''')
                tool.chmod(0o755)
            result = subprocess.run(['bash','update-server.sh',*args],cwd=d,env=dict(os.environ,PATH=d+':'+os.environ['PATH'],FAIL=fail,SAME=same,PARTIAL=partial,SUDO='sudo'),capture_output=True,text=True,timeout=10)
            self.log = (root/'calls').read_text()
            self.msg = result.stderr + self.log
            return result.returncode

    def test_scoped(self):
        self.assertEqual(self.run_script(),0,self.msg)
        self.assertIn('docker pull backend technique-worker frontend',self.log)
        self.assertNotIn('image prune',self.log)
        self.assertNotIn('remove-orphans',self.log)
        self.assertLess(self.log.index(' backend\ndocker exec'),self.log.index('migrate --check'))
        self.assertLess(self.log.index('migrate --check'),self.log.index(' technique-worker frontend\n',self.log.index('migrate --check')))
        self.assertIn('docker image rm trialexl/fittodoay-backend:rollback-8680715',self.log)
        self.assertNotIn('image rm unrelated',self.log)
        self.assertNotIn('image rm trialexl/fittodoay-backend:rollback-aaaaaaaaaaaa-cccccccccccc',self.log)

    def test_resume_after_backend_only(self):
        self.assertEqual(self.run_script(partial='1'),0,self.msg)
        self.assertIn('docker tag sha256:aaaaaaaaaaaa trialexl/fittodoay-backend:rollback-aaaaaaaaaaaa-cccccccccccc',self.log)
        self.assertIn('docker up -d --no-deps --no-build --pull never technique-worker frontend',self.log)
        self.assertIn('docker image rm trialexl/fittodoay-backend:rollback-8680715',self.log)

    def test_same_release_does_not_rotate_or_remove_history(self):
        self.assertEqual(self.run_script(same='1'),0,self.msg)
        self.assertNotIn('docker tag ',self.log)
        self.assertNotIn('docker image rm',self.log)
        self.assertIn('docker pull backend technique-worker frontend',self.log)

    def test_pull_failure_leaves_running_release_untouched(self):
        self.assertNotEqual(self.run_script(fail='pull backend'),0,self.msg)
        self.assertNotIn('docker up ',self.log)
        self.assertNotIn('docker tag ',self.log)

    def test_failed_readiness_keeps_rollback_tags_and_no_cleanup(self):
        self.assertNotEqual(self.run_script(fail='api/social/feed'),0,self.msg)
        self.assertIn('rollback-aaaaaaaaaaaa-cccccccccccc',self.log)
        self.assertNotIn('docker image rm',self.log)
