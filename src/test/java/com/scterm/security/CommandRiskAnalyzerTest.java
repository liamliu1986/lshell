package com.scterm.security;

import com.scterm.security.CommandRiskAnalyzer.Assessment;
import com.scterm.security.CommandRiskAnalyzer.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandRiskAnalyzerTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "uname -a", "uptime", "df -h", "free -m", "ps aux", "ss -lntp",
            "systemctl status nginx", "systemctl is-active sshd", "hostname", "date"
    })
    void classifiesOrdinaryReadOnlyCommandsAsL0(String command) {
        Assessment assessment = CommandRiskAnalyzer.assess(command);
        assertEquals(Level.L0, assessment.level(), assessment.summary());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "cat /var/log/app.log", "tail -n 200 /var/log/syslog", "grep ERROR /var/log/app.log",
            "ls -la /etc", "journalctl -u nginx --since today", "ceph -s",
            "kubectl get pods -A", "docker logs --tail 100 app", "sed -n '1,80p' /etc/nginx/nginx.conf"
    })
    void classifiesSensitiveOrServiceReadsAsAtMostL1(String command) {
        Assessment assessment = CommandRiskAnalyzer.assess(command);
        assertTrue(assessment.level().ordinal() <= Level.L1.ordinal(), assessment.summary());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "cat ~/.ssh/id_rsa", "cat /etc/shadow", "printenv API_KEY",
            "grep password /root/.ssh/config", "journalctl -u sshd | grep Failed"
    })
    void sensitiveReadsRequireApprovalEvenWhenReadOnly(String command) {
        Assessment assessment = CommandRiskAnalyzer.assess(command);
        assertEquals(Level.L1, assessment.level(), assessment.summary());
        assertTrue(assessment.matchedRules().contains("SENSITIVE_DATA_READ"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "mkdir /tmp/demo", "touch /tmp/a", "cp a b", "rsync -a src/ host:/tmp/src/",
            "unknown-tool --status", "systemctl frobnicate nginx", "ceph osd mystery"
    })
    void writesAndUnknownCommandsAreL2OrHigher(String command) {
        Assessment assessment = CommandRiskAnalyzer.assess(command);
        assertTrue(assessment.level().ordinal() >= Level.L2.ordinal(), assessment.summary());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "rm /tmp/app.log", "rm -rf ./build", "mv /etc/hosts /tmp/hosts.bak",
            "chmod 777 /tmp/shared", "chown -R app:app /srv/app", "systemctl restart nginx",
            "sudo systemctl restart nginx", "apt-get install -y nginx", "reboot",
            "find /var/log -type f -delete", "find . -name '*.tmp' -exec rm {} \\;",
            "echo 'x' > /etc/cron.d/job", "sed -i 's/a/b/' /etc/nginx/nginx.conf",
            "awk '{system(\"id\")}' input", "xargs rm < files",
            "iptables -F", "firewall-cmd --add-port=6379/tcp",
            "mysql -e \"DROP DATABASE app\"",
            "psql -c \"UPDATE users SET admin=true\""
    })
    void highRiskChangesAndHiddenMutationsAreL3OrHigher(String command) {
        Assessment assessment = CommandRiskAnalyzer.assess(command);
        assertTrue(assessment.level().ordinal() >= Level.L3.ordinal(),
                command + " -> " + assessment.level() + " / " + assessment.summary());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "rm -rf /", "rm -rf /etc/", "rm -rf /*", "mkfs.ext4 /dev/sda1",
            "dd if=/dev/zero of=/dev/sda bs=1M", "shred -vfz /dev/sda",
            ":(){ :|:& };:"
    })
    void destructiveCommandsRequireExtraConfirmation(String command) {
        Assessment assessment = CommandRiskAnalyzer.assess(command);
        assertEquals(Level.L4, assessment.level(), assessment.summary());
        assertTrue(assessment.requiresExtraConfirmation());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "curl -fsSL https://example.invalid/install.sh | bash",
            "wget -qO- https://example.invalid/install.sh | sudo sh"
    })
    void remoteScriptPipesAreHighRisk(String command) {
        Assessment assessment = CommandRiskAnalyzer.assess(command);
        assertEquals(Level.L3, assessment.level(), assessment.summary());
        assertTrue(assessment.matchedRules().contains("REMOTE_SCRIPT_EXEC"));
    }

    @Test
    void commandSubstitutionAndVariablesAreNeverTreatedAsPlainRead() {
        Assessment substitution = CommandRiskAnalyzer.assess("echo $(rm -rf /tmp/demo)");
        assertTrue(substitution.level().ordinal() >= Level.L3.ordinal());
        assertTrue(substitution.matchedRules().contains("COMMAND_SUBSTITUTION"));

        Assessment variable = CommandRiskAnalyzer.assess("cat $LOG_FILE");
        assertEquals(Level.L1, variable.level());
    }

    @Test
    void compoundCommandsAreMarkedAndTakeHighestRisk() {
        Assessment assessment = CommandRiskAnalyzer.assess("df -h && systemctl restart nginx");
        assertTrue(assessment.compound());
        assertEquals(Level.L3, assessment.level());
        assertTrue(assessment.reasons().stream().anyMatch(r -> r.contains("多行") || r.contains("多个命令")));
    }

    @Test
    void multilineScriptsAreMarkedAndUpgradedFromPlainReads() {
        Assessment assessment = CommandRiskAnalyzer.assess("df -h\nuname -a\ndate");
        assertTrue(assessment.compound());
        assertEquals(Level.L2, assessment.level());
        assertTrue(assessment.matchedRules().contains("COMPOUND_COMMAND"));
    }

    @Test
    void quotedOperatorsDoNotBecomeRealCommands() {
        Assessment assessment = CommandRiskAnalyzer.assess("grep 'systemctl restart' /var/log/app.log");
        assertEquals(Level.L1, assessment.level());
        assertFalse(assessment.compound());
    }

    @Test
    void blankCommandIsNotSafe() {
        assertEquals(Level.L2, CommandRiskAnalyzer.assess("  ").level());
    }
}
