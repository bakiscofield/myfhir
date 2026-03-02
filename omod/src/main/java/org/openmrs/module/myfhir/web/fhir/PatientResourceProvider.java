package org.openmrs.module.myfhir.web.fhir;

import java.util.ArrayList;
import java.util.List;

import ca.uhn.fhir.rest.annotation.Create;
import ca.uhn.fhir.rest.annotation.IdParam;
import ca.uhn.fhir.rest.annotation.Operation;
import ca.uhn.fhir.rest.annotation.OperationParam;
import ca.uhn.fhir.rest.annotation.OptionalParam;
import ca.uhn.fhir.rest.annotation.Read;
import ca.uhn.fhir.rest.annotation.ResourceParam;
import ca.uhn.fhir.rest.annotation.Search;
import ca.uhn.fhir.rest.annotation.Update;
import ca.uhn.fhir.rest.api.MethodOutcome;
import ca.uhn.fhir.rest.param.StringParam;
import ca.uhn.fhir.rest.param.TokenParam;
import ca.uhn.fhir.rest.server.IResourceProvider;
import ca.uhn.fhir.rest.server.exceptions.ResourceNotFoundException;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.IdType;
import org.hl7.fhir.r4.model.OperationOutcome;
import org.hl7.fhir.r4.model.Patient;
import org.openmrs.module.mycashier.Client;
import org.openmrs.module.mycashier.ClientAssurance;
import org.openmrs.module.mycashier.api.ClientService;
import org.openmrs.module.myfhir.api.translators.ClientToPatientTranslator;

public class PatientResourceProvider implements IResourceProvider {

	private final ClientService clientService;
	private final ClientToPatientTranslator translator;

	public PatientResourceProvider(ClientService clientService, ClientToPatientTranslator translator) {
		this.clientService = clientService;
		this.translator = translator;
	}

	@Override
	public Class<? extends IBaseResource> getResourceType() {
		return Patient.class;
	}

	@Read
	public Patient read(@IdParam IdType theId) {
		Client client = clientService.getClientByUuid(theId.getIdPart());
		if (client == null) {
			throw new ResourceNotFoundException("Patient not found for UUID: " + theId.getIdPart());
		}
		List<ClientAssurance> assurances = clientService.getClientAssurances(client);
		return translator.toFhirPatient(client, assurances);
	}

	@Search
	public List<Patient> search(
			@OptionalParam(name = Patient.SP_NAME) StringParam name,
			@OptionalParam(name = Patient.SP_GENDER) TokenParam gender) {

		List<Client> clients;

		if (name != null && name.getValue() != null && !name.getValue().isEmpty()) {
			clients = clientService.searchClients(name.getValue());
		} else {
			clients = clientService.getAllClients();
		}

		// Filter by gender if specified
		if (gender != null && gender.getValue() != null && !gender.getValue().isEmpty()) {
			String genderCode = mapGenderToCode(gender.getValue());
			if (genderCode != null) {
				List<Client> filtered = new ArrayList<Client>();
				for (Client c : clients) {
					if (genderCode.equalsIgnoreCase(c.getSex())) {
						filtered.add(c);
					}
				}
				clients = filtered;
			}
		}

		List<Patient> patients = new ArrayList<Patient>();
		for (Client client : clients) {
			List<ClientAssurance> assurances = clientService.getClientAssurances(client);
			patients.add(translator.toFhirPatient(client, assurances));
		}
		return patients;
	}

	@Create
	public MethodOutcome create(@ResourceParam Patient patient) {
		Client client = translator.toClient(patient);
		Client saved = clientService.saveClient(client);

		MethodOutcome outcome = new MethodOutcome();
		outcome.setId(new IdType("Patient", saved.getUuid()));
		outcome.setCreated(true);
		outcome.setResource(translator.toFhirPatient(saved, clientService.getClientAssurances(saved)));
		return outcome;
	}

	@Update
	public MethodOutcome update(@IdParam IdType theId, @ResourceParam Patient patient) {
		Client existing = clientService.getClientByUuid(theId.getIdPart());
		if (existing == null) {
			throw new ResourceNotFoundException("Patient not found for UUID: " + theId.getIdPart());
		}

		Client updated = translator.toClient(patient);
		updated.setId(existing.getId());
		updated.setUuid(existing.getUuid());
		// Preserve fields not mapped from FHIR
		if (updated.getPatientId() == null) {
			updated.setPatientId(existing.getPatientId());
		}
		updated.setUserId(existing.getUserId());
		updated.setLocalDateTime(existing.getLocalDateTime());

		Client saved = clientService.saveClient(updated);

		MethodOutcome outcome = new MethodOutcome();
		outcome.setId(new IdType("Patient", saved.getUuid()));
		outcome.setResource(translator.toFhirPatient(saved, clientService.getClientAssurances(saved)));
		return outcome;
	}

	// POST /Patient/$validate (valider un JSON envoyé dans le body)
	@Operation(name = "$validate", idempotent = true)
	public OperationOutcome validateBody(@OperationParam(name = "resource") Patient patient) {
		if (patient == null) {
			OperationOutcome oo = new OperationOutcome();
			addIssue(oo, OperationOutcome.IssueSeverity.ERROR, "invalid",
			    "Resource Patient est null ou invalide");
			return oo;
		}
		return validatePatient(patient);
	}

	// GET /Patient/{uuid}/$validate (valider un patient existant en base)
	@Operation(name = "$validate", idempotent = true)
	public OperationOutcome validateById(@IdParam IdType theId) {
		Patient patient = read(theId);
		return validatePatient(patient);
	}

	private OperationOutcome validatePatient(Patient patient) {
		OperationOutcome outcome = new OperationOutcome();

		// Patient.name (recommandé)
		if (!patient.hasName()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.WARNING, "required",
			    "Patient.name : aucun nom fourni");
		} else {
			for (int i = 0; i < patient.getName().size(); i++) {
				if (!patient.getName().get(i).hasFamily() && !patient.getName().get(i).hasText()) {
					addIssue(outcome, OperationOutcome.IssueSeverity.WARNING, "required",
					    "Patient.name[" + i + "] : family ou text devrait être renseigné");
				}
			}
		}

		// Patient.gender (recommandé)
		if (!patient.hasGender()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.WARNING, "required",
			    "Patient.gender : le genre n'est pas renseigné");
		}

		// Patient.birthDate (recommandé)
		if (!patient.hasBirthDate()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.WARNING, "required",
			    "Patient.birthDate : la date de naissance n'est pas renseignée");
		}

		// Patient.identifier (recommandé)
		if (!patient.hasIdentifier()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.WARNING, "required",
			    "Patient.identifier : aucun identifiant fourni");
		}

		// Contrainte pat-1 sur contact
		for (int i = 0; i < patient.getContact().size(); i++) {
			Patient.ContactComponent contact = patient.getContact().get(i);
			if (!contact.hasName() && !contact.hasTelecom()
			        && !contact.hasAddress() && !contact.hasOrganization()) {
				addIssue(outcome, OperationOutcome.IssueSeverity.ERROR, "invariant",
				    "Patient.contact[" + i + "] : contrainte pat-1 violée - "
				        + "doit contenir au moins name, telecom, address ou organization");
			}
		}

		// Patient.telecom (info)
		if (!patient.hasTelecom()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.INFORMATION, "informational",
			    "Patient.telecom : aucun moyen de contact fourni");
		}

		// Patient.active (info)
		if (!patient.hasActive()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.INFORMATION, "informational",
			    "Patient.active : statut non renseigné, considéré comme actif par défaut");
		}

		if (outcome.getIssue().isEmpty()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.INFORMATION, "informational",
			    "Validation réussie : aucun problème détecté");
		}

		return outcome;
	}

	private void addIssue(OperationOutcome outcome, OperationOutcome.IssueSeverity severity,
	        String code, String diagnostics) {
		outcome.addIssue()
		    .setSeverity(severity)
		    .setCode(OperationOutcome.IssueType.fromCode(code))
		    .setDiagnostics(diagnostics);
	}

	private String mapGenderToCode(String fhirGender) {
		if ("male".equalsIgnoreCase(fhirGender)) {
			return "M";
		} else if ("female".equalsIgnoreCase(fhirGender)) {
			return "F";
		}
		return null;
	}
}
