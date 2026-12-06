//
//  BluetoothTransport.swift
//  AllineChat
//
//  iOS ↔ ANDROID with no internet, over Bluetooth LE GATT.
//
//  MultipeerConnectivity cannot do this — it is Apple-only. BLE GATT is the
//  one radio protocol both platforms expose to third-party apps on equal
//  terms, so it is what makes an iPhone and an Android phone able to talk
//  here at all.
//
//  Each device runs BOTH roles at once:
//    • peripheral — advertises the service and hosts the inbox
//      characteristic other devices write into
//    • central    — scans for that same service and writes into whatever it
//      finds
//  Running both means neither side has to be designated "the server", which
//  is what lets two iPhones, or an iPhone and an Android, pair up in either
//  direction.
//
//  ANDROID SIDE (not implemented here — this is the contract it must match):
//    service        UUID  A11E0FF1-0000-1000-8000-00805F9B34FB
//    inbox (write)  UUID  A11E0FF2-0000-1000-8000-00805F9B34FB
//    name  (read)   UUID  A11E0FF3-0000-1000-8000-00805F9B34FB
//  Payload is UTF-8 JSON of `OfflineMessage`, split into MTU-sized chunks
//  framed as `<messageId>|<index>|<count>|<slice>` — BLE writes are capped
//  at ~180–512 bytes, so anything longer than a short line needs reassembly.
//

import Foundation
import CoreBluetooth

private let kServiceUUID = CBUUID(string: "A11E0FF1-0000-1000-8000-00805F9B34FB")
private let kInboxUUID   = CBUUID(string: "A11E0FF2-0000-1000-8000-00805F9B34FB")
private let kNameUUID    = CBUUID(string: "A11E0FF3-0000-1000-8000-00805F9B34FB")

@MainActor
final class BluetoothTransport: NSObject {
    weak var delegate: OfflineTransportDelegate?

    private var central: CBCentralManager?
    private var peripheralManager: CBPeripheralManager?
    private var inboxCharacteristic: CBMutableCharacteristic?

    /// Discovered devices we can write to, keyed by peripheral identifier.
    private var peripherals: [UUID: CBPeripheral] = [:]
    private var writable: [UUID: CBCharacteristic] = [:]
    private var names: [UUID: String] = [:]

    /// Partial inbound messages being reassembled, keyed by message id.
    private var inbound: [String: [Int: String]] = [:]
    private var inboundExpected: [String: Int] = [:]

    private let displayName: String

    init(displayName: String) {
        self.displayName = String(displayName.prefix(40))
        super.init()
    }

    var poweredOn: Bool { central?.state == .poweredOn }

    func start() {
        if central == nil {
            central = CBCentralManager(delegate: self, queue: .main)
        }
        if peripheralManager == nil {
            peripheralManager = CBPeripheralManager(delegate: self, queue: .main)
        }
    }

    func stop() {
        central?.stopScan()
        peripheralManager?.stopAdvertising()
        peripherals.values.forEach { central?.cancelPeripheralConnection($0) }
        peripherals.removeAll()
        writable.removeAll()
        names.removeAll()
        publish()
    }

    @discardableResult
    func send(_ message: OfflineMessage) -> Bool {
        guard let data = message.data,
              let json = String(data: data, encoding: .utf8),
              !writable.isEmpty else { return false }

        var sentToAny = false
        for (id, characteristic) in writable {
            guard let peripheral = peripherals[id] else { continue }
            // Ask the peer what it can actually take per write; fall back to
            // the conservative legacy MTU when it reports nothing useful.
            let budget = max(20, peripheral.maximumWriteValueLength(for: .withResponse) - 40)
            for chunk in Self.chunk(json, id: message.id, budget: budget) {
                guard let bytes = chunk.data(using: .utf8) else { continue }
                peripheral.writeValue(bytes, for: characteristic, type: .withResponse)
            }
            sentToAny = true
        }
        return sentToAny
    }

    /// `<id>|<index>|<count>|<slice>` — the reassembly framing described at
    /// the top of this file.
    static func chunk(_ json: String, id: String, budget: Int) -> [String] {
        let scalars = Array(json)
        guard !scalars.isEmpty else { return [] }
        let per = max(1, budget)
        var slices: [String] = []
        var i = 0
        while i < scalars.count {
            let j = min(i + per, scalars.count)
            slices.append(String(scalars[i..<j]))
            i = j
        }
        let count = slices.count
        return slices.enumerated().map { "\(id)|\($0.offset)|\(count)|\($0.element)" }
    }

    private func ingest(_ raw: String) {
        // Only split the first three separators: the JSON body itself
        // contains "|" freely.
        let parts = raw.split(separator: "|", maxSplits: 3, omittingEmptySubsequences: false)
        guard parts.count == 4,
              let index = Int(parts[1]), let total = Int(parts[2]) else { return }
        let id = String(parts[0])
        inbound[id, default: [:]][index] = String(parts[3])
        inboundExpected[id] = total
        guard let have = inbound[id], have.count == total else { return }
        let json = (0..<total).compactMap { have[$0] }.joined()
        inbound.removeValue(forKey: id)
        inboundExpected.removeValue(forKey: id)
        guard let data = json.data(using: .utf8), let message = OfflineMessage.decode(data) else { return }
        delegate?.transport(.bluetooth, didReceive: message)
    }

    private func publish() {
        let peers = peripherals.keys.map { id in
            OfflinePeer(
                id: "ble-\(id.uuidString)",
                name: names[id] ?? "Nearby device",
                route: .bluetooth,
                connected: writable[id] != nil
            )
        }
        .sorted { $0.name < $1.name }
        delegate?.transport(.bluetooth, didUpdate: peers)
    }
}

// MARK: - Central role (find others, write to them)

extension BluetoothTransport: CBCentralManagerDelegate {
    nonisolated func centralManagerDidUpdateState(_ central: CBCentralManager) {
        Task { @MainActor in
            guard central.state == .poweredOn else { return }
            central.scanForPeripherals(withServices: [kServiceUUID], options: nil)
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                                    advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let advertisedName = (advertisementData[CBAdvertisementDataLocalNameKey] as? String) ?? peripheral.name
        Task { @MainActor in
            peripherals[peripheral.identifier] = peripheral
            if let advertisedName { names[peripheral.identifier] = advertisedName }
            peripheral.delegate = self
            central.connect(peripheral, options: nil)
            publish()
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        Task { @MainActor in
            peripheral.discoverServices([kServiceUUID])
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral,
                                    error: Error?) {
        Task { @MainActor in
            writable.removeValue(forKey: peripheral.identifier)
            peripherals.removeValue(forKey: peripheral.identifier)
            publish()
        }
    }
}

extension BluetoothTransport: CBPeripheralDelegate {
    nonisolated func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        Task { @MainActor in
            for service in peripheral.services ?? [] where service.uuid == kServiceUUID {
                peripheral.discoverCharacteristics([kInboxUUID, kNameUUID], for: service)
            }
        }
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService,
                                error: Error?) {
        Task { @MainActor in
            for c in service.characteristics ?? [] {
                if c.uuid == kInboxUUID {
                    writable[peripheral.identifier] = c
                } else if c.uuid == kNameUUID {
                    peripheral.readValue(for: c)
                }
            }
            publish()
        }
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic,
                                error: Error?) {
        let value = characteristic.value
        let uuid = characteristic.uuid
        Task { @MainActor in
            guard uuid == kNameUUID, let value, let name = String(data: value, encoding: .utf8) else { return }
            names[peripheral.identifier] = name
            publish()
        }
    }
}

// MARK: - Peripheral role (be findable, receive writes)

extension BluetoothTransport: CBPeripheralManagerDelegate {
    nonisolated func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        Task { @MainActor in
            guard peripheral.state == .poweredOn else { return }
            let inbox = CBMutableCharacteristic(
                type: kInboxUUID, properties: [.write, .writeWithoutResponse],
                value: nil, permissions: [.writeable]
            )
            let nameChar = CBMutableCharacteristic(
                type: kNameUUID, properties: [.read],
                value: displayName.data(using: .utf8), permissions: [.readable]
            )
            let service = CBMutableService(type: kServiceUUID, primary: true)
            service.characteristics = [inbox, nameChar]
            inboxCharacteristic = inbox
            peripheral.removeAllServices()
            peripheral.add(service)
            peripheral.startAdvertising([
                CBAdvertisementDataServiceUUIDsKey: [kServiceUUID],
                CBAdvertisementDataLocalNameKey: displayName,
            ])
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager,
                                       didReceiveWrite requests: [CBATTRequest]) {
        let payloads = requests.compactMap { $0.value.flatMap { String(data: $0, encoding: .utf8) } }
        Task { @MainActor in
            for raw in payloads { ingest(raw) }
            if let first = requests.first {
                peripheral.respond(to: first, withResult: .success)
            }
        }
    }
}
