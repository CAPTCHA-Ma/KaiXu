"""从受控 PowerShell 环境启动，不将凭据放入命令行或日志。"""

import uvicorn

from .app import create_bridge

if __name__ == "__main__":
    uvicorn.run(
        create_bridge(),
        host="127.0.0.1",
        port=17881,
        timeout_keep_alive=65,
        proxy_headers=False,
        access_log=False,
        log_level="error",
        server_header=False,
    )
