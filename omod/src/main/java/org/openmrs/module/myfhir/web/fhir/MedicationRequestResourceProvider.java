package org.openmrs.module.myfhir.web.fhir;

import java.util.ArrayList;
import java.util.List;

import ca.uhn.fhir.rest.annotation.IdParam;
import ca.uhn.fhir.rest.annotation.Operation;
import ca.uhn.fhir.rest.annotation.OperationParam;
import ca.uhn.fhir.rest.annotation.OptionalParam;
import ca.uhn.fhir.rest.annotation.Read;
import ca.uhn.fhir.rest.annotation.Search;
import ca.uhn.fhir.rest.param.DateRangeParam;
import ca.uhn.fhir.rest.param.ReferenceParam;
import ca.uhn.fhir.rest.param.TokenParam;
import ca.uhn.fhir.rest.server.IResourceProvider;
import ca.uhn.fhir.rest.server.exceptions.ResourceNotFoundException;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.IdType;
import org.hl7.fhir.r4.model.MedicationRequest;
import org.hl7.fhir.r4.model.OperationOutcome;
import org.openmrs.module.mycashier.LignePrescription;
import org.openmrs.module.mycashier.Prescription;
import org.openmrs.module.mycashier.api.PrescriptionService;
import org.openmrs.module.myfhir.api.translators.PrescriptionToMedicationRequestTranslator;

/**
 * FHIR Resource Provider pour MedicationRequest.
 *
 * Endpoints exposés :
 *   GET /MedicationRequest/{prescriptionUuid-ligneId}               — Lire une ligne
 *   GET /MedicationRequest?group-identifier={prescriptionId}        — Toutes les lignes d'une ordonnance
 *   GET /MedicationRequest?patient={patientId}                      — Par patient
 *   GET /MedicationRequest?status={draft|active|completed}          — Par statut
 *   GET /MedicationRequest?authoring-practitioner={prescripteurId}  — Par prescripteur
 *   GET /MedicationRequest?date=ge2026-02-01&date=le2026-02-28     — Par plage de dates
 *   GET/POST /MedicationRequest/$validate                           — Validation
 *   GET /MedicationRequest/{id}/$validate                           — Validation par ID
 */
public class MedicationRequestResourceProvider implements IResourceProvider {

	private final PrescriptionService prescriptionService;
	private final PrescriptionToMedicationRequestTranslator translator;

	public MedicationRequestResourceProvider(PrescriptionService prescriptionService,
	        PrescriptionToMedicationRequestTranslator translator) {
		this.prescriptionService = prescriptionService;
		this.translator = translator;
	}

	@Override
	public Class<? extends IBaseResource> getResourceType() {
		return MedicationRequest.class;
	}

	/**
	 * GET /MedicationRequest/{prescriptionUuid-ligneId}
	 *
	 * Format de l'ID : {prescriptionUuid}-{ligneId}
	 * Le UUID contient des tirets, donc on prend le dernier tiret comme séparateur.
	 */
	@Read
	public MedicationRequest read(@IdParam IdType theId) {
		String idPart = theId.getIdPart();

		// Séparer prescriptionUuid et ligneId sur le dernier tiret
		int lastDash = idPart.lastIndexOf('-');
		if (lastDash < 0) {
			throw new ResourceNotFoundException("Format d'ID MedicationRequest invalide : " + idPart);
		}

		String prescriptionUuid = idPart.substring(0, lastDash);
		String ligneIdStr = idPart.substring(lastDash + 1);

		int ligneId;
		try {
			ligneId = Integer.parseInt(ligneIdStr);
		} catch (NumberFormatException e) {
			throw new ResourceNotFoundException("Format d'ID MedicationRequest invalide : " + idPart);
		}

		// Recherche directe par UUID (plus de scan complet)
		Prescription prescription = prescriptionService.getPrescriptionByUuid(prescriptionUuid);
		if (prescription == null) {
			throw new ResourceNotFoundException("MedicationRequest introuvable : " + idPart);
		}

		List<LignePrescription> lignes = prescriptionService.getAllLignesPrescriptions(prescription.getId());
		for (LignePrescription ligne : lignes) {
			if (ligne.getId() != null && ligne.getId() == ligneId) {
				return translator.toFhirMedicationRequest(prescription, ligne);
			}
		}

		throw new ResourceNotFoundException("MedicationRequest introuvable : " + idPart);
	}

	/**
	 * GET /MedicationRequest?[params]
	 *
	 * Paramètres de recherche supportés :
	 *   - patient          : ID du patient (Integer)
	 *   - status           : draft | active | completed
	 *   - group-identifier : ID de la prescription (regroupe toutes les lignes)
	 *   - authoring-practitioner : recherche par nom du prescripteur
	 *   - date             : plage de dates (ge/le)
	 */
	@Search
	public List<MedicationRequest> search(
	        @OptionalParam(name = MedicationRequest.SP_PATIENT) ReferenceParam patient,
	        @OptionalParam(name = MedicationRequest.SP_STATUS) TokenParam status,
	        @OptionalParam(name = "group-identifier") TokenParam groupIdentifier,
	        @OptionalParam(name = "authoring-practitioner") ReferenceParam practitioner,
	        @OptionalParam(name = MedicationRequest.SP_DATE) DateRangeParam dateRange) {

		// Cas 1 : Recherche par group-identifier (toutes les lignes d'une ordonnance)
		if (groupIdentifier != null && groupIdentifier.getValue() != null
		        && !groupIdentifier.getValue().isEmpty()) {
			return searchByGroupIdentifier(groupIdentifier.getValue(), status);
		}

		// Construire les paramètres de recherche
		Integer patientId = null;
		if (patient != null && patient.getValue() != null && !patient.getValue().isEmpty()) {
			try {
				patientId = Integer.parseInt(patient.getValue());
			} catch (NumberFormatException e) {
				// Patient UUID passé — pas supporté directement pour le moment
				return new ArrayList<MedicationRequest>();
			}
		}

		String dateDebut = null;
		String dateFin = null;
		if (dateRange != null) {
			if (dateRange.getLowerBoundAsInstant() != null) {
				dateDebut = new java.text.SimpleDateFormat("yyyy-MM-dd")
						.format(dateRange.getLowerBoundAsInstant());
			}
			if (dateRange.getUpperBoundAsInstant() != null) {
				dateFin = new java.text.SimpleDateFormat("yyyy-MM-dd")
						.format(dateRange.getUpperBoundAsInstant());
			}
		}

		String prescripteurName = null;
		if (practitioner != null && practitioner.getValue() != null
		        && !practitioner.getValue().isEmpty()) {
			prescripteurName = practitioner.getValue();
		}

		List<Prescription> prescriptions = prescriptionService.searchPrescriptionsList(
				patientId, dateDebut, dateFin, prescripteurName, null);

		return convertToMedicationRequests(prescriptions, status);
	}

	/**
	 * Recherche par group-identifier : retourne toutes les lignes d'une ordonnance.
	 * Le group-identifier correspond au prescription.id.
	 */
	private List<MedicationRequest> searchByGroupIdentifier(String groupId, TokenParam status) {
		List<MedicationRequest> results = new ArrayList<MedicationRequest>();

		Integer prescriptionId;
		try {
			prescriptionId = Integer.parseInt(groupId);
		} catch (NumberFormatException e) {
			return results;
		}

		Prescription prescription = prescriptionService.getPrescriptionById(prescriptionId);
		if (prescription == null) {
			return results;
		}

		List<LignePrescription> lignes = prescriptionService.getAllLignesPrescriptions(prescriptionId);
		for (LignePrescription ligne : lignes) {
			MedicationRequest mr = translator.toFhirMedicationRequest(prescription, ligne);
			if (mr != null && matchesStatusFilter(mr, status)) {
				results.add(mr);
			}
		}

		return results;
	}

	/**
	 * Convertit une liste de Prescriptions en MedicationRequests FHIR.
	 */
	private List<MedicationRequest> convertToMedicationRequests(
	        List<Prescription> prescriptions, TokenParam status) {
		List<MedicationRequest> results = new ArrayList<MedicationRequest>();

		for (Prescription prescription : prescriptions) {
			List<LignePrescription> lignes = prescriptionService.getAllLignesPrescriptions(
					prescription.getId());
			for (LignePrescription ligne : lignes) {
				MedicationRequest mr = translator.toFhirMedicationRequest(prescription, ligne);
				if (mr != null && matchesStatusFilter(mr, status)) {
					results.add(mr);
				}
			}
		}

		return results;
	}

	/**
	 * Vérifie si un MedicationRequest correspond au filtre de statut.
	 */
	private boolean matchesStatusFilter(MedicationRequest mr, TokenParam status) {
		if (status == null || status.getValue() == null || status.getValue().isEmpty()) {
			return true;
		}
		return status.getValue().equalsIgnoreCase(mr.getStatus().toCode());
	}

	// ──────────────────────────────────────────────────────────────
	//  Opérations $validate
	// ──────────────────────────────────────────────────────────────

	/**
	 * POST /MedicationRequest/$validate
	 * Valide un JSON MedicationRequest envoyé dans le body.
	 */
	@Operation(name = "$validate", idempotent = true)
	public OperationOutcome validateBody(
	        @OperationParam(name = "resource") MedicationRequest medicationRequest) {
		if (medicationRequest == null) {
			OperationOutcome oo = new OperationOutcome();
			addIssue(oo, OperationOutcome.IssueSeverity.ERROR, "invalid",
			    "Resource MedicationRequest est null ou invalide");
			return oo;
		}
		return validateMedicationRequest(medicationRequest);
	}

	/**
	 * GET /MedicationRequest/{id}/$validate
	 * Valide une prescription existante en base.
	 */
	@Operation(name = "$validate", idempotent = true)
	public OperationOutcome validateById(@IdParam IdType theId) {
		MedicationRequest mr = read(theId);
		return validateMedicationRequest(mr);
	}

	private OperationOutcome validateMedicationRequest(MedicationRequest mr) {
		OperationOutcome outcome = new OperationOutcome();

		// status requis (1..1)
		if (!mr.hasStatus()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.ERROR, "required",
			    "MedicationRequest.status : le statut est requis (1..1)");
		}

		// intent requis (1..1)
		if (!mr.hasIntent()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.ERROR, "required",
			    "MedicationRequest.intent : l'intention est requise (1..1)");
		}

		// medication[x] requis (1..1)
		if (!mr.hasMedicationCodeableConcept() && !mr.hasMedicationReference()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.ERROR, "required",
			    "MedicationRequest.medication[x] : le médicament est requis (1..1)");
		}

		// subject requis (1..1)
		if (!mr.hasSubject()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.ERROR, "required",
			    "MedicationRequest.subject : le sujet (patient) est requis (1..1)");
		}

		// authoredOn (recommandé)
		if (!mr.hasAuthoredOn()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.WARNING, "required",
			    "MedicationRequest.authoredOn : la date de prescription n'est pas renseignée");
		}

		// dosageInstruction (recommandé)
		if (!mr.hasDosageInstruction()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.WARNING, "required",
			    "MedicationRequest.dosageInstruction : aucune posologie fournie");
		}

		// requester (recommandé)
		if (!mr.hasRequester()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.WARNING, "required",
			    "MedicationRequest.requester : le prescripteur n'est pas renseigné");
		}

		// dispenseRequest.quantity (recommandé)
		if (!mr.hasDispenseRequest() || !mr.getDispenseRequest().hasQuantity()) {
			addIssue(outcome, OperationOutcome.IssueSeverity.WARNING, "required",
			    "MedicationRequest.dispenseRequest.quantity : la quantité à délivrer n'est pas renseignée");
		}

		// Vérifier la codification du médicament
		if (mr.hasMedicationCodeableConcept()) {
			CodeableConcept med = mr.getMedicationCodeableConcept();
			if (!med.hasCoding()) {
				addIssue(outcome, OperationOutcome.IssueSeverity.INFORMATION, "informational",
				    "MedicationRequest.medication : pas de codification standard (CIP/ATC/SNOMED). "
				            + "Seul le texte libre est disponible.");
			}
		}

		// Vérifier la codification de la voie d'administration
		if (mr.hasDosageInstruction() && !mr.getDosageInstruction().isEmpty()) {
			org.hl7.fhir.r4.model.Dosage dosage = mr.getDosageInstruction().get(0);
			if (dosage.hasRoute() && !dosage.getRoute().hasCoding()) {
				addIssue(outcome, OperationOutcome.IssueSeverity.INFORMATION, "informational",
				    "MedicationRequest.dosageInstruction.route : pas de code SNOMED pour la voie '"
				            + dosage.getRoute().getText() + "'");
			}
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
}
