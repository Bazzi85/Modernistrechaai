import unittest, os
from app import app
class ServerTest(unittest.TestCase):
    def setUp(self):
        os.environ['APP_TOKEN']='test-token'; self.c=app.test_client(); self.h={'Authorization':'Bearer test-token'}
    def test_no_auth(self): self.assertEqual(self.c.post('/ask',json={}).status_code,401)
    def test_empty(self): self.assertEqual(self.c.post('/ask',json={},headers=self.h).status_code,400)
    def test_bad_image(self): self.assertEqual(self.c.post('/ask',json={'image':'bad'},headers=self.h).status_code,400)
    def test_bad_text(self): self.assertEqual(self.c.post('/ask',json={'text':12},headers=self.h).status_code,400)
if __name__=='__main__': unittest.main()
