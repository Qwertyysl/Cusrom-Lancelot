package android.net.metrics;

/** Stub compile sahaja — kelas sebenar dalam framework.jar (netd_event_listener_interface). */
public interface INetdEventListener extends android.os.IInterface {
    void onDnsEvent(int netId, int eventType, int returnCode, int latencyMs, String hostname,
            String[] ipAddresses, int ipAddressesCount, int uid) throws android.os.RemoteException;
    void onPrivateDnsValidationEvent(int netId, String ipAddress, String hostname, boolean validated)
            throws android.os.RemoteException;
    void onConnectEvent(int netId, int error, int latencyMs, String ipAddr, int port, int uid)
            throws android.os.RemoteException;
    void onWakeupEvent(String prefix, int uid, int ethertype, int ipNextHeader, byte[] dstHw,
            String srcIp, String dstIp, int srcPort, int dstPort, long timestampNs) throws android.os.RemoteException;
    void onTcpSocketStatsEvent(int[] networkIds, int[] sentPackets, int[] lostPackets, int[] rttUs,
            int[] sentAckDiffMs) throws android.os.RemoteException;
    void onNat64PrefixEvent(int netId, boolean added, String prefixString, int prefixLength)
            throws android.os.RemoteException;
    int getInterfaceVersion() throws android.os.RemoteException;
    String getInterfaceHash() throws android.os.RemoteException;

    abstract class Stub extends android.os.Binder implements INetdEventListener {
        public static final String DESCRIPTOR = "android.net.metrics.INetdEventListener";
        public Stub() { }
        @Override public android.os.IBinder asBinder() { return this; }
    }
}
