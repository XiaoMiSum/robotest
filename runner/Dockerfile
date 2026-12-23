# syntax=docker/dockerfile:1
#
# RoboTest Runner 一次性执行器镜像（WP-4.1）。
# 由服务端 RunnerOrchestrator 按批次拉起为一次性 Docker 容器 / K8s Job/Pod：
# 只读根文件系统、cap-drop ALL、非特权、非 root；启动参数全部经环境变量注入，
# Runner 自身不读数据库、无配置文件（docs/04-detailed-design/09-runner/02-runner-core.md）。
#
# 构建：docker build -t robotest/runner:1.0.0 runner
# 运行：docker run 由编排器注入 ROBOTEST_RUNNER_* 环境变量并传入子命令 start。

FROM node:22-bookworm-slim

# slim 基础镜像不含 ca-certificates，且部分构建网络对 Debian 源 / 浏览器下载存在 TLS 中间代理，
# 需在构建期临时放宽校验（仅在安装阶段生效，装完即移除）。受信网络可传
# --build-arg APT_INSECURE_VERIFY=false。Debian 官方 http 源在受限网络下不可用，默认改用 HTTPS 镜像，
# 可用 --build-arg APT_MIRROR 覆盖。
ARG APT_MIRROR=https://mirrors.aliyun.com
ARG APT_INSECURE_VERIFY=true
# npm/corepack 走 npmmirror 镜像，规避构建网络直连 npmjs 不稳定；可用 --build-arg NPM_REGISTRY 覆盖。
ARG NPM_REGISTRY=https://registry.npmmirror.com
# Chromium 等浏览器二进制从 npmmirror 镜像下载，规避构建网络直连 Playwright CDN 过慢的问题；
# 可通过 --build-arg PLAYWRIGHT_DOWNLOAD_HOST=https://cdn.playwright.dev 切回官方源。
ARG PLAYWRIGHT_DOWNLOAD_HOST=https://cdn.npmmirror.com/binaries/playwright

# 浏览器安装到镜像内只读固定目录，运行期只读取；HOME 指向 /tmp（编排器唯一可写挂载）以避免只读根文件系统写入失败。
ENV PLAYWRIGHT_BROWSERS_PATH=/ms-playwright \
    NODE_ENV=production \
    HOME=/tmp

WORKDIR /app

# slim 基础镜像不含 CA；先装 ca-certificates，使后续 corepack/pnpm 能正常校验 npmmirror 的 HTTPS 证书。
# 受限网络下 bootstrap 阶段临时放宽 apt TLS 校验，安装后立即清理。
RUN set -eux; \
    sed -i "s|http://deb.debian.org|${APT_MIRROR}|g" /etc/apt/sources.list.d/debian.sources; \
    printf 'Acquire::https::Verify-Peer "false";\nAcquire::https::Verify-SNI "false";\n' > /etc/apt/apt.conf.d/99insecure; \
    apt-get update; \
    apt-get install -y --no-install-recommends ca-certificates; \
    rm -f /etc/apt/apt.conf.d/99insecure; \
    rm -rf /var/lib/apt/lists/*

# 锁定与仓库一致的 pnpm 版本，保证 lockfile 可复现。构建网络对 HTTPS 有中间代理重签，临时关闭校验（仅本层）。
RUN NODE_TLS_REJECT_UNAUTHORIZED=0 COREPACK_NPM_REGISTRY=${NPM_REGISTRY} corepack enable \
    && NODE_TLS_REJECT_UNAUTHORIZED=0 COREPACK_NPM_REGISTRY=${NPM_REGISTRY} corepack prepare pnpm@10.33.2 --activate

# 先安装依赖（含编译所需 devDependencies）后编译，最后裁剪为生产依赖。
# pnpm 自带 fetch 不读 NODE_TLS_REJECT_UNAUTHORIZED，需额外 strict_ssl=false 才能通过中间代理。
COPY package.json pnpm-lock.yaml ./
RUN NODE_TLS_REJECT_UNAUTHORIZED=0 npm_config_registry=${NPM_REGISTRY} npm_config_strict_ssl=false pnpm install --frozen-lockfile

COPY tsconfig.json ./
COPY src ./src
RUN pnpm run build

# 构建期安装 Chromium 系统依赖与浏览器（apt 包 + 浏览器下载），运行期无需联网安装。
# APT_INSECURE_VERIFY=true 时临时放宽 TLS 校验并注入系统 CA，安装结束后立即清理，不残留到运行镜像。
RUN set -eux; \
    sed -i "s|http://deb.debian.org|${APT_MIRROR}|g" /etc/apt/sources.list.d/debian.sources; \
    if [ "${APT_INSECURE_VERIFY}" = "true" ]; then \
        printf 'Acquire::https::Verify-Peer "false";\nAcquire::https::Verify-SNI "false";\n' > /etc/apt/apt.conf.d/99insecure; \
        export NODE_TLS_REJECT_UNAUTHORIZED=0; \
    fi; \
    export PLAYWRIGHT_DOWNLOAD_HOST="${PLAYWRIGHT_DOWNLOAD_HOST}"; \
    pnpm exec playwright install --with-deps chromium; \
    rm -f /etc/apt/apt.conf.d/99insecure; \
    apt-get clean; \
    rm -rf /var/lib/apt/lists/*

# 移除构建期 devDependencies，缩小运行镜像体积。
RUN pnpm prune --prod

# 非 root 运行：Chromium 以用户命名空间沙箱启动，无需 --no-sandbox。
# 只读根文件系统下仅 /tmp 可写，故 HOME=/tmp（见上方 ENV）。
RUN groupadd --system --gid 1001 runner \
    && useradd --system --uid 1001 --gid runner --home-dir /tmp --shell /usr/sbin/nologin runner \
    && chmod -R a+rX /ms-playwright

USER runner

# 编排器不覆盖命令，采用镜像默认 CMD 传入子命令 `start`。
ENTRYPOINT ["node", "dist/src/cli/bin.js"]
CMD ["start"]
