/* **** BEGIN LICENSE BLOCK *****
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
 */
package org.dcm4che3.audit.keycloak;

import static org.junit.Assert.assertTrue;

import java.io.File;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Checks the WildFly/JBoss module descriptor of keycloak-core for the Jackson modules that
 * Keycloak's JsonSerialization needs at runtime, such as jackson-datatype-jdk8.
 */
public class KeycloakCoreModuleTest {

    @Test
    public void keycloakCoreModuleDeclaresJacksonDatatypeJdk8() throws Exception {
        File descriptor = new File(
                System.getProperty("user.dir"),
                "../dcm4che-jboss-modules/src/main/modules/org/keycloak/keycloak-core/main/module.xml");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document = factory.newDocumentBuilder().parse(descriptor);
        Element module = document.getDocumentElement();
        NodeList dependencies = module.getElementsByTagNameNS(module.getNamespaceURI(), "module");

        boolean found = false;
        for (int i = 0; i < dependencies.getLength(); i++) {
            if ("com.fasterxml.jackson.datatype.jackson-datatype-jdk8"
                    .equals(((Element) dependencies.item(i)).getAttribute("name"))) {
                found = true;
                break;
            }
        }

        assertTrue("org.keycloak.keycloak-core module.xml must depend on "
                + "com.fasterxml.jackson.datatype.jackson-datatype-jdk8 (needed by JsonSerialization)", found);
    }
}
