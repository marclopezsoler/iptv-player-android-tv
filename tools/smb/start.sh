#!/bin/sh
# Four small file servers for SmbTest, reachable from this computer only: ./start.sh, then SMB_TEST=1 ./gradlew testDebugUnitTest --tests '*SmbTest'; ./start.sh stop
cd "$(dirname "$0")" || exit 1
names="usual old guests ancient"
for n in $names; do docker rm -f "stream-smb-$n" >/dev/null 2>&1; done
[ "$1" = stop ] && exit 0
docker build -q -t stream-smb . || exit 1
run() { docker run -d --rm --name "stream-smb-$1" -p "127.0.0.1:$2:445" stream-smb "$3" >/dev/null; }
run usual 1445 ""
run old 1446 "server max protocol = SMB2_10"
run guests 1447 "map to guest = Bad User"
run ancient 1448 "server max protocol = NT1"
sleep 2
