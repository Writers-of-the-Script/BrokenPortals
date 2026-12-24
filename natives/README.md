## Building

CI: `.forgejo/workflows/portal-natives.yml` Run manually from the Actions tab after the first push.

Locally:

```sh
cd natives/portal_rapier
docker build -t portal-zigbuild container/zigbuild --build-arg RUST_VERSION=nightly-2026-01-29
docker run --rm -v "$PWD:/io" -w /io/rapier portal-zigbuild cargo zigbuild --release --target x86_64-unknown-linux-gnu.2.17
# Windows: container/xwin, then: cargo xwin build --release --target x86_64-pc-windows-msvc
```
