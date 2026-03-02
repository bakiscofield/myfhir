package org.openmrs.module.myfhir.api.translators;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import org.hl7.fhir.r4.model.Address;
import org.hl7.fhir.r4.model.BooleanType;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Coding;
import org.hl7.fhir.r4.model.ContactPoint;
import org.hl7.fhir.r4.model.Enumerations;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.HumanName;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.IntegerType;
import org.hl7.fhir.r4.model.Meta;
import org.hl7.fhir.r4.model.Narrative;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.StringType;
import org.hl7.fhir.utilities.xhtml.NodeType;
import org.hl7.fhir.utilities.xhtml.XhtmlNode;
import org.openmrs.module.mycashier.Assurance;
import org.openmrs.module.mycashier.Client;
import org.openmrs.module.mycashier.ClientAssurance;

public class ClientToPatientTranslator {
	
	private static final String EXTENSION_BASE = "http://myfhir.openmrs.org/fhir/StructureDefinition/";

	private static final String IDENTIFIER_SYSTEM = "http://myfhir.openmrs.org/fhir/mycashier-client-id";

	private static final String MARITAL_STATUS_SYSTEM = "http://terminology.hl7.org/CodeSystem/v3-MaritalStatus";

	private static final String IDENTIFIER_TYPE_SYSTEM = "http://terminology.hl7.org/CodeSystem/v2-0203";

	private static final String CONTACT_ROLE_SYSTEM = "http://terminology.hl7.org/CodeSystem/v2-0131";

	public Patient toFhirPatient(Client client, List<ClientAssurance> clientAssurances) {
		if (client == null) {
			return null;
		}

		Patient patient = new Patient();

		// id
		patient.setId(client.getUuid());

		// meta.lastUpdated + meta.profile
		Meta meta = new Meta();
		if (client.getLocalDateTime() != null) {
			meta.setLastUpdated(Date.from(client.getLocalDateTime().atZone(ZoneId.systemDefault()).toInstant()));
		}
		meta.addProfile("http://hl7.org/fhir/StructureDefinition/Patient");
		patient.setMeta(meta);

		// identifier (patientId) avec type MR (Medical Record Number)
		if (client.getPatientId() != null) {
			Identifier identifier = new Identifier();
			identifier.setSystem(IDENTIFIER_SYSTEM);
			identifier.setValue(String.valueOf(client.getPatientId()));
			identifier.setUse(Identifier.IdentifierUse.OFFICIAL);
			CodeableConcept identifierType = new CodeableConcept();
			identifierType.addCoding(new Coding()
			    .setSystem(IDENTIFIER_TYPE_SYSTEM)
			    .setCode("MR")
			    .setDisplay("Medical Record Number"));
			identifier.setType(identifierType);
			patient.addIdentifier(identifier);
		}

		// active (inversed retired: 0 -> active=true, 1 -> active=false)
		if (client.getRetired() != null) {
			patient.setActive(client.getRetired() == 0);
		} else {
			patient.setActive(true);
		}

		// name avec use=official
		HumanName humanName = new HumanName();
		humanName.setUse(HumanName.NameUse.OFFICIAL);
		humanName.setFamily(client.getName());
		if (client.getFirstnames() != null && !client.getFirstnames().isEmpty()) {
			for (String given : client.getFirstnames().split("\\s+")) {
				if (!given.isEmpty()) {
					humanName.addGiven(given);
				}
			}
		}
		// text = affichage complet du nom
		StringBuilder fullName = new StringBuilder();
		if (client.getFirstnames() != null && !client.getFirstnames().isEmpty()) {
			fullName.append(client.getFirstnames());
		}
		if (client.getName() != null && !client.getName().isEmpty()) {
			if (fullName.length() > 0) {
				fullName.append(" ");
			}
			fullName.append(client.getName());
		}
		if (fullName.length() > 0) {
			humanName.setText(fullName.toString());
		}
		patient.addName(humanName);

		// telecom (phone) avec use=mobile
		if (client.getTelephone() != null && !client.getTelephone().isEmpty()) {
			patient.addTelecom(new ContactPoint()
			    .setSystem(ContactPoint.ContactPointSystem.PHONE)
			    .setUse(ContactPoint.ContactPointUse.MOBILE)
			    .setValue(client.getTelephone())
			    .setRank(1));
		}

		// gender
		if (client.getSex() != null) {
			String sex = client.getSex().toUpperCase();
			if ("M".equals(sex)) {
				patient.setGender(Enumerations.AdministrativeGender.MALE);
			} else if ("F".equals(sex)) {
				patient.setGender(Enumerations.AdministrativeGender.FEMALE);
			} else {
				patient.setGender(Enumerations.AdministrativeGender.UNKNOWN);
			}
		}

		// birthDate
		if (client.getBirthDate() != null) {
			patient.setBirthDate(Date.from(client.getBirthDate().atStartOfDay(ZoneId.systemDefault()).toInstant()));
		}

		// deceased (basé sur retired: si retired=1 et pas active, on considère potentiellement décédé)
		// On expose deceasedBoolean=false par défaut (le patient n'est pas décédé)
		patient.setDeceased(new BooleanType(false));

		// address avec use=home et type=physical
		if (client.getAddress() != null && !client.getAddress().isEmpty()) {
			Address address = new Address();
			address.setUse(Address.AddressUse.HOME);
			address.setType(Address.AddressType.PHYSICAL);
			address.setText(client.getAddress());
			// Tenter de parser l'adresse si elle contient des virgules (ville, pays...)
			String[] parts = client.getAddress().split(",");
			if (parts.length >= 1) {
				address.addLine(parts[0].trim());
			}
			if (parts.length >= 2) {
				address.setCity(parts[1].trim());
			}
			if (parts.length >= 3) {
				address.setState(parts[2].trim());
			}
			if (parts.length >= 4) {
				address.setCountry(parts[3].trim());
			}
			patient.addAddress(address);
		}

		// maritalStatus avec codes FHIR standards (V3-MaritalStatus)
		if (client.getSituationMatrimoniale() != null && !client.getSituationMatrimoniale().isEmpty()) {
			CodeableConcept marital = new CodeableConcept();
			String code = mapMaritalStatusToCode(client.getSituationMatrimoniale());
			String display = mapMaritalStatusToDisplay(code);
			marital.addCoding(new Coding()
			    .setSystem(MARITAL_STATUS_SYSTEM)
			    .setCode(code)
			    .setDisplay(display));
			marital.setText(client.getSituationMatrimoniale());
			patient.setMaritalStatus(marital);
		}

		// contact (accompagnant) -> Patient.contact.name + Patient.contact.telecom
		// Contrainte FHIR pat-1 : contact DOIT contenir au moins name, telecom, address ou organization
		boolean hasAccompagnant = client.getAccompagnant() != null && !client.getAccompagnant().isEmpty();
		boolean hasTelAccompagnant = client.getTelephoneAccompagnant() != null && !client.getTelephoneAccompagnant().isEmpty();
		if (hasAccompagnant || hasTelAccompagnant) {
			Patient.ContactComponent contact = new Patient.ContactComponent();
			if (hasAccompagnant) {
				HumanName contactName = new HumanName();
				contactName.setText(client.getAccompagnant());
				contact.setName(contactName);
			}
			if (hasTelAccompagnant) {
				contact.addTelecom(new ContactPoint()
				    .setSystem(ContactPoint.ContactPointSystem.PHONE)
				    .setValue(client.getTelephoneAccompagnant()));
			}
			patient.addContact(contact);
		}

		// communication (langue par défaut: français)
		Patient.PatientCommunicationComponent communication = new Patient.PatientCommunicationComponent();
		CodeableConcept language = new CodeableConcept();
		language.addCoding(new Coding()
		    .setSystem("urn:ietf:bcp:47")
		    .setCode("fr")
		    .setDisplay("French"));
		language.setText("Français");
		communication.setLanguage(language);
		communication.setPreferred(true);
		patient.addCommunication(communication);

		// Extension: profession
		if (client.getProfession() != null && !client.getProfession().isEmpty()) {
			patient.addExtension(new Extension()
			    .setUrl(EXTENSION_BASE + "profession")
			    .setValue(new StringType(client.getProfession())));
		}

		// Extension: age (champ existant sur Client)
		if (client.getAge() != null) {
			patient.addExtension(new Extension()
			    .setUrl(EXTENSION_BASE + "age")
			    .setValue(new IntegerType(client.getAge())));
		}

		// assurances (repeating extension) avec plus de détails
		if (clientAssurances != null) {
			for (ClientAssurance ca : clientAssurances) {
				Assurance assurance = ca.getAssurance();
				if (assurance != null) {
					Extension assuranceExt = new Extension().setUrl(EXTENSION_BASE + "assurance");
					assuranceExt.addExtension(new Extension("name", new StringType(assurance.getName())));
					if (assurance.getUuid() != null) {
						assuranceExt.addExtension(new Extension("uuid", new StringType(assurance.getUuid())));
					}
					if (assurance.getAddress() != null) {
						assuranceExt.addExtension(new Extension("address", new StringType(assurance.getAddress())));
					}
					if (assurance.getTelephone() != null) {
						assuranceExt.addExtension(new Extension("telephone", new StringType(assurance.getTelephone())));
					}
					if (ca.getNumeroMatricule() != null) {
						assuranceExt.addExtension(new Extension("numeroMatricule", new StringType(ca.getNumeroMatricule())));
					}
					if (ca.getDatePeremption() != null) {
						assuranceExt.addExtension(new Extension("datePeremption", new StringType(ca.getDatePeremption())));
					}
					patient.addExtension(assuranceExt);
				}
			}
		}

		// text (Narrative) - résumé lisible du patient
		Narrative narrative = new Narrative();
		narrative.setStatus(Narrative.NarrativeStatus.GENERATED);
		XhtmlNode div = new XhtmlNode(NodeType.Element, "div");
		div.addText(buildNarrativeText(client));
		narrative.setDiv(div);
		patient.setText(narrative);

		return patient;
	}

	private String buildNarrativeText(Client client) {
		StringBuilder sb = new StringBuilder();
		if (client.getFirstnames() != null) {
			sb.append(client.getFirstnames());
		}
		if (client.getName() != null) {
			if (sb.length() > 0) sb.append(" ");
			sb.append(client.getName());
		}
		if (client.getSex() != null) {
			sb.append(", ").append("M".equals(client.getSex()) ? "Masculin" : "Féminin");
		}
		if (client.getBirthDate() != null) {
			sb.append(", né(e) le ").append(client.getBirthDate());
		}
		if (client.getAddress() != null) {
			sb.append(", ").append(client.getAddress());
		}
		return sb.toString();
	}

	private String mapMaritalStatusToCode(String situationMatrimoniale) {
		if (situationMatrimoniale == null) return "UNK";
		String lower = situationMatrimoniale.toLowerCase().trim();
		if (lower.contains("célibataire") || lower.contains("celibataire") || lower.equals("single")) {
			return "S";
		} else if (lower.contains("marié") || lower.contains("marie") || lower.equals("married")) {
			return "M";
		} else if (lower.contains("divorcé") || lower.contains("divorce") || lower.equals("divorced")) {
			return "D";
		} else if (lower.contains("veuf") || lower.contains("veuve") || lower.equals("widowed")) {
			return "W";
		} else if (lower.contains("séparé") || lower.contains("separe") || lower.equals("separated")) {
			return "L";
		} else if (lower.contains("union") || lower.contains("concubin")) {
			return "T";
		}
		return "UNK";
	}

	private String mapMaritalStatusToDisplay(String code) {
		if ("S".equals(code)) {
			return "Never Married";
		} else if ("M".equals(code)) {
			return "Married";
		} else if ("D".equals(code)) {
			return "Divorced";
		} else if ("W".equals(code)) {
			return "Widowed";
		} else if ("L".equals(code)) {
			return "Legally Separated";
		} else if ("T".equals(code)) {
			return "Domestic partner";
		}
		return "unknown";
	}
	
	public Client toClient(Patient patient) {
		if (patient == null) {
			return null;
		}

		Client client = new Client();

		// uuid
		if (patient.getIdElement() != null && patient.getIdElement().getIdPart() != null) {
			client.setUuid(patient.getIdElement().getIdPart());
		}

		// identifier -> patientId (chercher par system ou par type MR)
		for (Identifier identifier : patient.getIdentifier()) {
			if (IDENTIFIER_SYSTEM.equals(identifier.getSystem())) {
				try {
					client.setPatientId(Integer.parseInt(identifier.getValue()));
				}
				catch (NumberFormatException e) {
					// ignore invalid patientId
				}
				break;
			}
			// Aussi accepter par type MR si le system n'est pas spécifié
			if (identifier.hasType() && identifier.getType().hasCoding()) {
				for (Coding coding : identifier.getType().getCoding()) {
					if ("MR".equals(coding.getCode())) {
						try {
							client.setPatientId(Integer.parseInt(identifier.getValue()));
						}
						catch (NumberFormatException e) {
							// ignore
						}
						break;
					}
				}
			}
		}

		// active -> retired (inversed)
		if (patient.hasActive()) {
			client.setRetired(patient.getActive() ? 0 : 1);
		}

		// name (préférer le nom avec use=OFFICIAL, sinon prendre le premier)
		if (patient.hasName()) {
			HumanName name = null;
			for (HumanName hn : patient.getName()) {
				if (HumanName.NameUse.OFFICIAL.equals(hn.getUse())) {
					name = hn;
					break;
				}
			}
			if (name == null) {
				name = patient.getNameFirstRep();
			}
			client.setName(name.getFamily());
			if (name.hasGiven()) {
				StringBuilder firstnames = new StringBuilder();
				for (StringType given : name.getGiven()) {
					if (firstnames.length() > 0) {
						firstnames.append(" ");
					}
					firstnames.append(given.getValue());
				}
				client.setFirstnames(firstnames.toString());
			}
		}

		// telecom (phone - prendre le premier numéro de téléphone)
		for (ContactPoint telecom : patient.getTelecom()) {
			if (ContactPoint.ContactPointSystem.PHONE.equals(telecom.getSystem())) {
				client.setTelephone(telecom.getValue());
				break;
			}
		}

		// gender
		if (patient.hasGender()) {
			switch (patient.getGender()) {
				case MALE:
					client.setSex("M");
					break;
				case FEMALE:
					client.setSex("F");
					break;
				default:
					client.setSex(null);
					break;
			}
		}

		// birthDate
		if (patient.hasBirthDate()) {
			client.setBirthDate(patient.getBirthDate().toInstant().atZone(ZoneId.systemDefault()).toLocalDate());
		}

		// address (recombiner les parties structurées ou utiliser le text)
		if (patient.hasAddress()) {
			Address address = patient.getAddressFirstRep();
			if (address.hasText()) {
				client.setAddress(address.getText());
			} else {
				// Reconstruire depuis les parties structurées
				StringBuilder addr = new StringBuilder();
				if (address.hasLine()) {
					for (StringType line : address.getLine()) {
						if (addr.length() > 0) addr.append(", ");
						addr.append(line.getValue());
					}
				}
				if (address.hasCity()) {
					if (addr.length() > 0) addr.append(", ");
					addr.append(address.getCity());
				}
				if (address.hasState()) {
					if (addr.length() > 0) addr.append(", ");
					addr.append(address.getState());
				}
				if (address.hasCountry()) {
					if (addr.length() > 0) addr.append(", ");
					addr.append(address.getCountry());
				}
				if (addr.length() > 0) {
					client.setAddress(addr.toString());
				}
			}
		}

		// maritalStatus -> situationMatrimoniale (préférer le text, sinon le display du coding)
		if (patient.hasMaritalStatus()) {
			if (patient.getMaritalStatus().hasText()) {
				client.setSituationMatrimoniale(patient.getMaritalStatus().getText());
			} else if (patient.getMaritalStatus().hasCoding()) {
				Coding coding = patient.getMaritalStatus().getCodingFirstRep();
				client.setSituationMatrimoniale(
				    coding.hasDisplay() ? coding.getDisplay() : coding.getCode());
			}
		}

		// contact -> accompagnant (chercher le contact avec role Emergency Contact)
		if (patient.hasContact()) {
			Patient.ContactComponent contact = patient.getContactFirstRep();
			if (contact.hasName()) {
				if (contact.getName().hasText()) {
					client.setAccompagnant(contact.getName().getText());
				} else {
					// Reconstruire le nom depuis given + family
					StringBuilder contactName = new StringBuilder();
					if (contact.getName().hasGiven()) {
						for (StringType given : contact.getName().getGiven()) {
							if (contactName.length() > 0) contactName.append(" ");
							contactName.append(given.getValue());
						}
					}
					if (contact.getName().hasFamily()) {
						if (contactName.length() > 0) contactName.append(" ");
						contactName.append(contact.getName().getFamily());
					}
					if (contactName.length() > 0) {
						client.setAccompagnant(contactName.toString());
					}
				}
			}
			for (ContactPoint telecom : contact.getTelecom()) {
				if (ContactPoint.ContactPointSystem.PHONE.equals(telecom.getSystem())) {
					client.setTelephoneAccompagnant(telecom.getValue());
					break;
				}
			}
		}

		// profession (extension)
		Extension professionExt = patient.getExtensionByUrl(EXTENSION_BASE + "profession");
		if (professionExt != null && professionExt.getValue() instanceof StringType) {
			client.setProfession(((StringType) professionExt.getValue()).getValue());
		}

		// age (extension)
		Extension ageExt = patient.getExtensionByUrl(EXTENSION_BASE + "age");
		if (ageExt != null && ageExt.getValue() instanceof IntegerType) {
			client.setAge(((IntegerType) ageExt.getValue()).getValue());
		}

		return client;
	}
}
