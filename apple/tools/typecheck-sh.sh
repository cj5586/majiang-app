#!/bin/bash
set -e
rm -rf /tmp/tc && mkdir -p /tmp/tc
cd /mnt/d/project/majiang-app/apple/Majiang
while IFS= read -r f; do
  cp "$f" /tmp/tc/
done < <(find . -name '*.swift' | grep -v -E 'AppDelegate|LocalHTTPServer|NativeBridge|QRScanner|SceneDelegate|Server/WsServer|WebViewController|LanBroadcaster|LanHost|LanScanner|DeviceIdentity|SecureJsonFile|GameRuntime')
cat > /tmp/tc/Stub.swift <<'EOF'
import Foundation
final class WsServer {
    static let shared = WsServer()
    func broadcastRoomState(_ roomId: String) {}
}
final class SecureJsonFile {
    private(set) var isTampered = false
    private(set) var lastSaveFailure: String?
    init(directory: URL, name: String) {}
    func load() -> String? { nil }
    func save(_ json: String) -> Bool { true }
    func noteSaveFailure(_ text: String) {}
}
EOF
cd /tmp/tc
/opt/swift/usr/bin/swiftc -typecheck *.swift 2>&1 | grep -E 'error:' | head -20
echo "---done"
