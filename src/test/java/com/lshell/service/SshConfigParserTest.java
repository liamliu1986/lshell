package com.lshell.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshConfigParserTest {

    @Test
    void parsesConcreteHostBlocks() {
        String config = """
                # global comment
                Host prod-web
                    HostName 10.0.0.10
                    User deploy
                    Port 2222
                    IdentityFile ~/.ssh/id_ed25519
                    IdentityFile ~/.ssh/ignored

                Host db
                    HostName = 10.0.0.20 # trailing comment
                    USER = "dbadmin"
                    Port=not-a-port
                """;
        List<SshConfigParser.ParsedHost> hosts = SshConfigParser.parse(config);
        assertEquals(2, hosts.size());
        SshConfigParser.ParsedHost web = hosts.get(0);
        assertEquals("prod-web", web.alias());
        assertEquals("10.0.0.10", web.hostName());
        assertEquals(2222, web.port());
        assertEquals("deploy", web.user());
        assertEquals("~/.ssh/id_ed25519", web.identityFile());

        SshConfigParser.ParsedHost db = hosts.get(1);
        assertEquals("db", db.alias());
        assertEquals("10.0.0.20", db.hostName());
        assertEquals(22, db.port());
        assertEquals("dbadmin", db.user());
        assertNull(db.identityFile());
    }

    @Test
    void skipsWildcardAndMatchBlocks() {
        String config = """
                Host *
                    User root
                    Port 2200
                Host !bad *.example.com
                    HostName ignored.example.com
                Host valid
                    HostName valid.example.com
                Match host foo
                    User matched
                Host after-match
                    HostName after.example.com
                    User alice
                """;
        List<SshConfigParser.ParsedHost> hosts = SshConfigParser.parse(config);
        assertEquals(2, hosts.size());
        assertEquals("valid", hosts.get(0).alias());
        assertEquals("valid.example.com", hosts.get(0).hostName());
        assertNull(hosts.get(0).user());
        assertEquals("after-match", hosts.get(1).alias());
        assertEquals("alice", hosts.get(1).user());
    }

    @Test
    void defaultsHostNameToAliasAndHandlesBlankInput() {
        assertTrue(SshConfigParser.parse(null).isEmpty());
        assertTrue(SshConfigParser.parse("   \n# only comment").isEmpty());
        List<SshConfigParser.ParsedHost> hosts = SshConfigParser.parse("Host box\n  Port 22\n");
        assertEquals(1, hosts.size());
        assertEquals("box", hosts.get(0).hostName());
        assertNull(hosts.get(0).user());
        assertNull(hosts.get(0).identityFile());
    }

    @Test
    void supportsQuotedValuesAndInlineHashInsideQuotes() {
        String config = """
                Host "quoted host"
                    HostName 'host.example.com'
                    User "bob"
                    IdentityFile "/keys/my key"
                    Port 443
                """;
        List<SshConfigParser.ParsedHost> hosts = SshConfigParser.parse(config);
        assertEquals(1, hosts.size());
        assertEquals("quoted host", hosts.get(0).alias());
        assertEquals("host.example.com", hosts.get(0).hostName());
        assertEquals("bob", hosts.get(0).user());
        assertEquals("/keys/my key", hosts.get(0).identityFile());
        assertEquals(443, hosts.get(0).port());
    }
}
