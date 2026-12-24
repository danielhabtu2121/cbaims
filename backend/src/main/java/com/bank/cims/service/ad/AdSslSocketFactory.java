package com.bank.cims.service.ad;

import javax.net.SocketFactory;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;

/**
 * Thread-scoped SocketFactory for JNDI LDAPS connections so custom truststore
 * and LDAPS hostname-verification parameters can be applied without mutating JVM-wide SSLContext.
 */
public class AdSslSocketFactory extends SSLSocketFactory {

    private static final ThreadLocal<AdSslSocketFactory> CURRENT = new ThreadLocal<>();

    private final SSLSocketFactory delegate;
    private final boolean verifyHostname;

    public AdSslSocketFactory(SSLSocketFactory delegate, boolean verifyHostname) {
        this.delegate = delegate;
        this.verifyHostname = verifyHostname;
    }

    public static void bindForCurrentThread(SSLSocketFactory delegate, boolean verifyHostname) {
        CURRENT.set(new AdSslSocketFactory(delegate, verifyHostname));
    }

    public static void clearCurrentThread() {
        CURRENT.remove();
    }

    @SuppressWarnings("unused") // Invoked reflectively by JNDI via java.naming.ldap.factory.socket
    public static SocketFactory getDefault() {
        AdSslSocketFactory bound = CURRENT.get();
        if (bound != null) {
            return bound;
        }
        return SSLSocketFactory.getDefault();
    }

    private Socket configure(Socket socket) {
        if (socket instanceof SSLSocket sslSocket) {
            SSLParameters params = sslSocket.getSSLParameters();
            params.setEndpointIdentificationAlgorithm(verifyHostname ? "LDAPS" : null);
            sslSocket.setSSLParameters(params);
        }
        return socket;
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return delegate.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return delegate.getSupportedCipherSuites();
    }

    @Override
    public Socket createSocket() throws IOException {
        return configure(delegate.createSocket());
    }

    @Override
    public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
        return configure(delegate.createSocket(s, host, port, autoClose));
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        return configure(delegate.createSocket(host, port));
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
        return configure(delegate.createSocket(host, port, localHost, localPort));
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return configure(delegate.createSocket(host, port));
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
        return configure(delegate.createSocket(address, port, localAddress, localPort));
    }
}
