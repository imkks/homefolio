#!/bin/bash
# Homefolio Gradle wrapper for Muse VM: IPv6 daemon IPC + proxy + egress CA truststore.
# Recipe via Ajam Ali / doraemon, 25 Dec 2026. Credentials read from env at runtime, never persisted.
set -e
cd "$(dirname "$0")"
export JAVA_HOME=$(ls -d ~/workspace/tools/jdk-17* | head -1)
export ANDROID_HOME=~/workspace/tools/android-sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
export GRADLE_USER_HOME=~/workspace/tools/gradle-home
# Truststore: JDK cacerts + VM egress CA (rebuild if CA rotated)
CA=/usr/local/share/ca-certificates/hatch-egress-ca.crt
TS=~/workspace/tools/truststore.jks
if [ -f "$CA" ]; then
  FP=$(openssl x509 -in "$CA" -noout -fingerprint -sha256 2>/dev/null | cut -d= -f2)
  if [ ! -f "$TS" ] || [ "$(cat ~/workspace/tools/truststore.ca-fp 2>/dev/null)" != "$FP" ]; then
    cp "$JAVA_HOME/lib/security/cacerts" "$TS"; chmod +w "$TS"
    "$JAVA_HOME/bin/keytool" -importcert -noprompt -alias hatch-egress-ca -file "$CA" -keystore "$TS" -storepass changeit >/dev/null 2>&1 || true
    echo "$FP" > ~/workspace/tools/truststore.ca-fp
  fi
  TS_OPTS="-Djavax.net.ssl.trustStore=$TS -Djavax.net.ssl.trustStorePassword=changeit"
else TS_OPTS=""; fi
export JAVA_TOOL_OPTIONS="-Djava.net.preferIPv6Addresses=true -Djava.net.preferIPv4Stack=false -Djdk.http.auth.tunneling.disabledSchemes= -Djdk.http.auth.proxying.disabledSchemes= $TS_OPTS"
# Proxy system properties parsed from https_proxy env
PROXY_ARGS=$(python3 - <<'PY'
import os,urllib.parse
u=urllib.parse.urlparse(os.environ.get('https_proxy') or os.environ.get('HTTPS_PROXY') or '')
args=[]
if u.hostname:
    for s in ('https','http'):
        args += [f'-D{s}.proxyHost={u.hostname}', f'-D{s}.proxyPort={u.port or 443}']
        if u.username: args += [f'-D{s}.proxyUser={urllib.parse.unquote(u.username)}']
        if u.password: args += [f'-D{s}.proxyPassword={urllib.parse.unquote(u.password)}']
print(' '.join(args))
PY
)
exec ~/workspace/tools/gradle-8.14.3/bin/gradle $PROXY_ARGS --console=plain "$@"
