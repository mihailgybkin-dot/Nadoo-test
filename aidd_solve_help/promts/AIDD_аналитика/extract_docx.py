# -*- coding: utf-8 -*-
import re
import os
path = os.path.join(os.path.dirname(__file__), 'docx_extract', 'word', 'document.xml')
with open(path, 'r', encoding='utf-8') as f:
    xml = f.read()
texts = re.findall(r'<w:t[^>]*>([^<]*)</w:t>', xml)
out = '\n'.join(t.strip() for t in texts if t.strip())
outpath = os.path.join(os.path.dirname(__file__), 'docx_text.txt')
with open(outpath, 'w', encoding='utf-8') as f:
    f.write(out)
print('Done', len(texts), 'fragments')
