/* ***** BEGIN LICENSE BLOCK *****
 * Version: MPL 1.1/GPL 2.0/LGPL 2.1
 *
 * The contents of this file are subject to the Mozilla Public License Version
 * 1.1 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 * http://www.mozilla.org/MPL/
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
 * for the specific language governing rights and limitations under the
 * License.
 *
 * The Original Code is part of dcm4che, an implementation of DICOM(TM) in
 * Java(TM), hosted at https://github.com/dcm4che.
 *
 * The Initial Developer of the Original Code is
 * Agfa Healthcare.
 * Portions created by the Initial Developer are Copyright (C) 2013
 * the Initial Developer. All Rights Reserved.
 *
 * Contributor(s):
 * See @authors listed below
 *
 * Alternatively, the contents of this file may be used under the terms of
 * either the GNU General Public License Version 2 or later (the "GPL"), or
 * the GNU Lesser General Public License Version 2.1 or later (the "LGPL"),
 * in which case the provisions of the GPL or the LGPL are applicable instead
 * of those above. If you wish to allow use of your version of this file only
 * under the terms of either the GPL or the LGPL, and not to allow others to
 * use your version of this file under the terms of the MPL, indicate your
 * decision by deleting the provisions above and replace them with the notice
 * and other provisions required by the GPL or the LGPL. If you do not delete
 * the provisions above, a recipient may use your version of this file under
 * the terms of any one of the MPL, the GPL or the LGPL.
 *
 * ***** END LICENSE BLOCK ***** */

package org.dcm4che3.net;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.security.GeneralSecurityException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;

/**
 * @author Gunter Zeilinger <gunterze@gmail.com>
 *
 */
class TCPListener implements Listener {

    /**
     * Maximum time {@link #close()} waits for the listener thread to leave {@link ServerSocket#accept()}.
     */
    private static final long ACCEPT_EXIT_TIMEOUT_MS = 5000;

    private final Connection conn;
    private final TCPProtocolHandler handler;
    private final ServerSocket ss;

    /**
     * Held by the listener thread while it is inside {@link ServerSocket#accept()}. On Linux, the kernel
     * socket stays in LISTEN state until the accepting thread has left its blocking poll()/accept() call,
     * even after {@link ServerSocket#close()} has returned, so a bind to the same port right after close()
     * can fail with "Address already in use". {@link #close()} acquires this lock to wait for that.
     */
    private final ReentrantLock acceptLock = new ReentrantLock();

    public TCPListener(Connection conn, TCPProtocolHandler handler)
            throws IOException, GeneralSecurityException {
        try {
        
            this.conn = conn;
            this.handler = handler;
            ss = conn.isTls() ? createTLSServerSocket(conn) : new ServerSocket();
            conn.setReceiveBufferSize(ss);
            ss.bind(conn.getBindPoint(), conn.getBacklog());
            conn.getDevice().execute(new Runnable(){
    
                @Override
                public void run() { listen(); }
            });
        
        } catch (IOException e) {
            throw new IOException("Unable to start TCPListener on "+conn.getHostname()+":"+conn.getPort(), e);
        }
    }

    private ServerSocket createTLSServerSocket(Connection conn)
            throws IOException, GeneralSecurityException {
        SSLContext sslContext = conn.getDevice().sslContext();
        SSLServerSocketFactory ssf = sslContext.getServerSocketFactory();
        SSLServerSocket ss = (SSLServerSocket) ssf.createServerSocket();
        ss.setEnabledProtocols(conn.tlsProtocols());
        ss.setEnabledCipherSuites(conn.getTlsCipherSuites());
        ss.setNeedClientAuth(conn.isTlsNeedClientAuth());
        return ss;
    }

    private void listen() {
        SocketAddress sockAddr = ss.getLocalSocketAddress();
        Connection.LOG.info("Start TCP Listener on {}", sockAddr);
        try {
            while (!ss.isClosed()) {
                Connection.LOG.debug("Wait for connection on {}", sockAddr);
                Socket s = accept();
                ConnectionMonitor monitor = conn.getDevice() != null
                        ? conn.getDevice().getConnectionMonitor()
                        : null;
                if (conn.isBlackListed(s.getInetAddress())) {
                    if (monitor != null)
                        monitor.onConnectionRejectedBlacklisted(conn, s);
                    Connection.LOG.info("Reject blacklisted connection {}", s);
                    conn.close(s);
                } else {
                    try {
                        conn.setSocketSendOptions(s);
                        if (s instanceof SSLSocket) {
                            ((SSLSocket) s).startHandshake();
                        }
                    } catch (Throwable e) {
                        if (monitor != null)
                            monitor.onConnectionRejected(conn, s, e);
                        Connection.LOG.warn("Reject connection {}:",s, e);
                        conn.close(s);
                        continue;
                    }

                    if (monitor != null)
                        monitor.onConnectionAccepted(conn, s);
                    Connection.LOG.info("Accept connection {}", s);
                    try {
                        handler.onAccept(conn, s);
                    } catch (Throwable e) {
                        Connection.LOG.warn("Exception on accepted connection {}:",s, e);
                        conn.close(s);
                    }
                }
            }
        } catch (Throwable e) {
            if (!ss.isClosed()) // ignore exception caused by close()
                Connection.LOG.error("Exception on listing on {}:", sockAddr, e);
        }
        Connection.LOG.info("Stop TCP Listener on {}", sockAddr);
    }

    private Socket accept() throws IOException {
        acceptLock.lock();
        try {
            return ss.accept();
        } finally {
            acceptLock.unlock();
        }
    }

    @Override
    public SocketAddress getEndPoint() {
        return ss.getLocalSocketAddress();
    }

    /**
     * Closes the server socket and waits (bounded) until the listener thread has left
     * {@link ServerSocket#accept()}, so that the port is released by the OS when this method
     * returns and can be bound again immediately.
     */
    @Override
    public void close() throws IOException {
         try {
            ss.close();
        } catch (Throwable e) {
            // Ignore errors when closing the server socket.
        }
        awaitAcceptExited();
    }

    private void awaitAcceptExited() {
        boolean interrupted = Thread.interrupted(); // a stale interrupt must not skip the wait
        try {
            if (acceptLock.tryLock(ACCEPT_EXIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                acceptLock.unlock();
            } else {
                Connection.LOG.warn("TCP Listener on {} did not leave accept() within {} ms after close",
                        ss.getLocalSocketAddress(), ACCEPT_EXIT_TIMEOUT_MS);
            }
        } catch (InterruptedException e) {
            interrupted = true;
            Connection.LOG.warn("Interrupted while waiting for TCP Listener on {} to leave accept()",
                    ss.getLocalSocketAddress());
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
