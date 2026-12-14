package com.sacco.mvp.clients.exit.service;

import com.sacco.mvp.accounting.service.GeneralLedgerService;
import com.sacco.mvp.clients.exit.dto.ClientExitModels.*;
import com.sacco.mvp.clients.exit.repository.ClientExitRepository;
import com.sacco.mvp.clients.onboarding.service.OnboardingService;
import com.sacco.mvp.security.AppUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ClientExitService {
    private final ClientExitRepository exits;
    private final OnboardingService clients;
    private final GeneralLedgerService access;

    @Transactional(readOnly=true)
    public View view(AppUserPrincipal actor, UUID client, int page) {
        clients.client(actor,client);
        if (page<0 || page>10000) throw invalid("changed");
        var current=exits.current(actor.getSaccoId(),client);
        var history=exits.history(actor.getSaccoId(),client,page);
        return new View(current.eventId(),current.state(),history.stream().limit(25).toList(),
            exits.blockers(actor,client),history.size()>25,current.state().equals("EXIT_REQUESTED")
                && access.reviewerAllowed(actor,"CLIENT_EXIT",current.reviewRequest()));
    }

    @Transactional
    public void change(AppUserPrincipal actor, UUID client, Command input) {
        clients.client(actor,client);
        access.requireActor(actor,input.action()==Action.CONFIRM?"CLIENT_EXIT_CONFIRM":"CLIENT_EXIT_REQUEST");
        String reason=input.reason().strip(), evidence=input.evidence().strip();
        if (reason.isEmpty() || reason.length()>500 || evidence.length()>500) throw invalid("reason");
        var command=new Command(input.requestKey(),input.expected(),input.action(),reason,evidence);
        String institution=actor.getSaccoId();
        exits.lock(institution,client);
        var previous=exits.event(institution,client,command.requestKey());
        if (previous!=null) {
            if (!previous.action().equals(command.action().name()) || !previous.reason().equals(reason)
                || !previous.evidence().equals(evidence) || !actor.getMemberId().toString().equals(previous.actor())) throw invalid("changed");
            return;
        }
        var current=exits.current(institution,client);
        if (!Objects.equals(current.eventId(),command.expected()) ||
            (command.action()==Action.REQUEST ? !current.state().matches("NONE|CANCELLED") : !current.state().equals("EXIT_REQUESTED"))) {
            throw invalid("changed");
        }
        if (command.action()==Action.CONFIRM && exits.blocked(institution,client)) throw invalid("blocked");
        if(command.action()==Action.CONFIRM) access.requireReviewer(actor,"CLIENT_EXIT",current.reviewRequest());
        exits.record(actor,client,command);
        if(command.action()==Action.REQUEST) access.pinReviewer(actor,"CLIENT_EXIT",actor.getStationId(),"",command.requestKey());
    }

    private static IllegalArgumentException invalid(String code) {
        return new IllegalArgumentException("clientExit.error."+code);
    }
}
