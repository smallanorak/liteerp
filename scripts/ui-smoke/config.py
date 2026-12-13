"""自测公共配置：默认连本机 vite dev（5173）与 dev 种子库。

环境变量可覆盖：ERP_BASE / ERP_USER / ERP_PASSWORD / ERP_TENANT。
"""
import os

BASE = os.environ.get("ERP_BASE", "http://localhost:5173")
USER = os.environ.get("ERP_USER", "admin")
PWD = os.environ.get("ERP_PASSWORD", "admin123")
TENANT = os.environ.get("ERP_TENANT", "demo")
